package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.FakeServer
import io.github.cwripley1.chadhello.shared.ServiceException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BankMoveTest {
    private val fake = FakeServer()
    private val replies = fake.replies
    private val requests = fake.requests
    private val real = PlaidEnvironment.PRODUCTION
    private val checking = LinkedBank("item-1", "Checking Bank", "access-production-token-one", real)
    private val brokerage = LinkedBank("item-2", "Brokerage", "access-production-token-two", real)
    private val fakeBank = LinkedBank("item-3", "Fake Bank", "access-sandbox-token-three", PlaidEnvironment.SANDBOX)
    private var state = FinanceState(
        clientId = "client", sandboxSecret = "sandbox-secret", productionSecret = "real-secret", packageReady = true,
        environment = real, banks = listOf(fakeBank, checking, brokerage), productionLinks = 3
    )
    private val update: suspend ((FinanceState) -> FinanceState) -> FinanceState = { change -> change(state).also { state = it } }
    private fun mover(environment: PlaidEnvironment = real) = BankMove(
        ServerFinanceRepository("app.id", { "session" }, update, fake.address, environment),
        update
    )

    @After
    fun stop() = fake.close()

    private val loads = 200 to """{"accounts":[{"account_id":"a","name":"Checking","mask":"0000","type":"depository","balances":{"current":10,"iso_currency_code":"USD"}}],
        "transactions":[],"holdings":[],"securities":[],"errors":[],"needsSignIn":false}"""

    /** What the server says when the real banks move: keys saved, link count kept, then each bank imported and loaded. */
    private fun serverAccepts() {
        replies += 200 to """{"ok":true}"""
        replies += 200 to """{"used":3}"""
        replies += 200 to """{"id":"s1","name":"Checking Bank","environment":"production"}"""
        replies += loads
        replies += 200 to """{"id":"s2","name":"Brokerage","environment":"production"}"""
        replies += loads
    }

    private fun failure(action: suspend () -> Unit): String =
        assertThrows(ServiceException::class.java) { runBlocking { action() } }.message.orEmpty()

    @Test
    fun movesTheRealBanksAndLeavesTheTestBankOut() = runBlocking {
        serverAccepts()
        mover().move()
        assertEquals(
            listOf("PUT /plaid/keys", "POST /plaid/real-links", "POST /plaid/banks/import", "GET /plaid/banks/s1", "POST /plaid/banks/import", "GET /plaid/banks/s2"),
            requests.map { it.line.removeSuffix(" HTTP/1.1") }
        )
        val keys = JSONObject(requests[0].body)
        assertEquals("production client real-secret", "${keys["environment"]} ${keys["clientId"]} ${keys["secret"]}")
        assertEquals(3, JSONObject(requests[1].body)["used"])
        assertEquals("access-production-token-one Checking Bank", JSONObject(requests[2].body).let { "${it["accessToken"]} ${it["name"]}" })
        assertTrue(requests.none { it.body.contains("sandbox") })
        assertEquals(setOf(real), state.moved)
        assertEquals(setOf(real), state.serverKeys)
        // The phone keeps its copy until the user deletes it.
        assertEquals(listOf(fakeBank, checking, brokerage), state.banks)
        assertEquals("real-secret", state.productionSecret)
    }

    @Test
    fun movingTheSameBanksTwiceIsSafe() = runBlocking {
        serverAccepts()
        mover().move()
        val once = state
        serverAccepts()
        mover().move()
        assertEquals(once, state)
        // The server answers both times with the same bank, and keeps one of each.
        assertEquals(listOf("s1", "s2", "s1", "s2"), requests.filter { it.line.startsWith("GET") }.map { it.line.substringAfter("banks/").substringBefore(" ") })
        assertEquals(3, state.productionLinks)
    }

    @Test
    fun nothingChangesUnlessEveryBankLoadsThroughTheServer() {
        replies += 200 to """{"ok":true}"""
        replies += 200 to """{"used":3}"""
        replies += 200 to """{"id":"s1","name":"Checking Bank","environment":"production"}"""
        replies += 200 to """{"accounts":[],"transactions":[],"holdings":[],"securities":[],"errors":["ITEM_LOGIN_REQUIRED"],"needsSignIn":true}"""
        replies += 200 to """{"id":"s2","name":"Brokerage","environment":"production"}"""
        replies += loads
        val before = state
        assertTrue(failure { mover().move() }.startsWith("Checking Bank didn't load"))
        assertEquals(before, state)
    }

    @Test
    fun aRefusedBankStopsTheMove() {
        replies += 200 to """{"ok":true}"""
        replies += 200 to """{"used":3}"""
        replies += 502 to """{"error":"plaid_error","code":"INVALID_ACCESS_TOKEN"}"""
        val before = state
        assertThrows(PlaidException::class.java) { runBlocking { mover().move() } }
        assertEquals(before, state)
    }

    @Test
    fun handsALinkThePhoneNeverFinishedToTheServer() = runBlocking {
        state = state.copy(pending = listOf(PendingLink("public-production-x", "New Bank", real)))
        replies += 200 to """{"ok":true}"""
        replies += 200 to """{"id":"s9","name":"New Bank","environment":"production"}"""
        replies += 200 to """{"used":4}"""
        replies += 200 to """{"id":"s1","name":"Checking Bank","environment":"production"}"""
        replies += loads
        replies += 200 to """{"id":"s2","name":"Brokerage","environment":"production"}"""
        replies += loads
        mover().move()
        assertEquals(listOf("PUT /plaid/keys", "POST /plaid/banks"), requests.take(2).map { it.line.removeSuffix(" HTTP/1.1") })
        assertEquals("public-production-x", JSONObject(requests[1].body)["publicToken"])
        assertTrue(state.pending.isEmpty())
        assertEquals(setOf(real), state.moved)
    }

    @Test
    fun deletesThePhoneCopyOnlyAfterCheckingAgain() = runBlocking {
        assertTrue(failure { mover().deletePhoneCopy() }.contains("first"))
        serverAccepts()
        mover().move()
        serverAccepts()
        mover().deletePhoneCopy()
        assertEquals(12, requests.size)
        assertEquals(listOf(fakeBank), state.banks)
        assertEquals("", state.productionSecret)
        assertEquals("sandbox-secret", state.sandboxSecret)
        assertEquals("client", state.clientId) // Still needed to move the test keys.
        assertTrue(state.hasKeys(real))
        assertFalse(state.hasPhoneCopy(real))
        assertEquals(SetupStep.DONE, setupStep(state))
    }

    @Test
    fun keepsThePhoneCopyIfTheCheckFails() = runBlocking {
        serverAccepts()
        mover().move()
        val moved = state
        replies += 503 to "{}"
        failure { mover().deletePhoneCopy() }
        assertEquals(moved, state)
    }

    @Test
    fun movesFakeBanksTheSameWay() = runBlocking {
        state = state.copy(environment = PlaidEnvironment.SANDBOX)
        replies += 200 to """{"ok":true}"""
        replies += 200 to """{"id":"s3","name":"Fake Bank","environment":"sandbox"}"""
        replies += loads
        mover(PlaidEnvironment.SANDBOX).move()
        assertEquals(listOf("PUT /plaid/keys", "POST /plaid/banks/import", "GET /plaid/banks/s3"), requests.map { it.line.removeSuffix(" HTTP/1.1") })
        assertTrue(requests.none { it.body.contains("production") })
        assertEquals(setOf(PlaidEnvironment.SANDBOX), state.moved)
        assertEquals(setOf(PlaidEnvironment.SANDBOX), state.serverKeys)
    }

    @Test
    fun deletingBothCopiesForgetsTheClientId() = runBlocking {
        state = state.copy(environment = PlaidEnvironment.SANDBOX, productionSecret = "", banks = listOf(fakeBank))
        repeat(2) {
            replies += 200 to """{"ok":true}"""
            replies += 200 to """{"id":"s3","name":"Fake Bank","environment":"sandbox"}"""
            replies += loads
        }
        mover(PlaidEnvironment.SANDBOX).move()
        mover(PlaidEnvironment.SANDBOX).deletePhoneCopy()
        assertEquals("", state.sandboxSecret)
        assertEquals("", state.clientId)
        assertTrue(state.banks.isEmpty())
        assertTrue(state.hasKeys(PlaidEnvironment.SANDBOX))
    }

    @Test
    fun remembersWhatMoved() {
        val saved = state.copy(userId = "u", moved = setOf(real))
        assertEquals(saved, financeState(saved.toJson()))
        // Saved by a version from before the move.
        val old = JSONObject(saved.toJson()).apply { remove("moved") }
        assertTrue(financeState(old.toString()).moved.isEmpty())
    }
}
