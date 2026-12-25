package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.shared.FakeServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerFinanceRepositoryTest {
    private val fake = FakeServer()
    private val replies = fake.replies
    private val requests = fake.requests
    private var session: String? = "session"
    private var state = FinanceState(clientId = "client", sandboxSecret = "sandbox-secret", productionSecret = "real-secret")
    private val repository = ServerFinanceRepository("app.id", { session }, { change -> change(state).also { state = it } }, fake.address)

    @After
    fun stop() = fake.close()

    private fun <T : Exception> failure(type: Class<T>, action: suspend () -> Unit): String =
        assertThrows(type) { runBlocking { action() } }.message.orEmpty()

    private val linked = 200 to """{"id":"b1","name":"My Bank"}"""

    @Test
    fun sendsOnlyTheSandboxKeys() = runBlocking {
        replies += 200 to """{"ok":true}"""
        repository.saveKeys(state.clientId, state.sandboxSecret)
        assertEquals("PUT /plaid/keys HTTP/1.1", requests.single().line)
        assertEquals("Bearer session", requests.single().authorization)
        val body = JSONObject(requests.single().body)
        assertEquals("sandbox client sandbox-secret", "${body["environment"]} ${body["clientId"]} ${body["secret"]}")
        assertFalse(requests.single().body.contains("real-secret"))
    }

    @Test
    fun aRealBankRepositorySendsOnlyTheRealKeys() = runBlocking {
        replies += 200 to """{"ok":true}"""
        ServerFinanceRepository("app.id", { session }, { change -> change(state).also { state = it } }, fake.address, PlaidEnvironment.PRODUCTION).saveKeys(state.clientId, state.productionSecret)
        val body = JSONObject(requests.single().body)
        assertEquals("production client real-secret", "${body["environment"]} ${body["clientId"]} ${body["secret"]}")
        assertFalse(requests.single().body.contains("sandbox-secret"))
    }

    @Test
    fun linksRealBanksThroughTheServer() = runBlocking {
        val realBanks = ServerFinanceRepository("app.id", { session }, { change -> change(state).also { state = it } }, fake.address, PlaidEnvironment.PRODUCTION)
        replies += 200 to """{"linkToken":"link-1"}"""
        replies += 200 to """{"id":"b1","name":"My Bank","environment":"production"}"""
        replies += 200 to """{"banks":[{"id":"b0","name":"Fake","environment":"sandbox"},{"id":"b1","name":"My Bank","environment":"production"}],"unfinished":[],"expired":[]}"""
        replies += 200 to """{"used":4}"""
        assertEquals("link-1", realBanks.startLink(LinkKind.BANK))
        assertEquals("production", JSONObject(requests[0].body)["environment"])
        realBanks.finishLink("public-production-1", "My Bank")
        assertTrue(state.pending.isEmpty())
        assertEquals(1, state.productionLinks) // Counted on the phone too, as soon as the link is used.
        assertFalse(state.sandboxDone)
        assertEquals(listOf(ServerBank("b1", "My Bank")), realBanks.banks().banks)
        assertEquals(4, realBanks.realLinksUsed())
    }

    @Test
    fun listsOnlyFakeBanksForFakeBanks() = runBlocking {
        // An older server sends no environment, and only had fake banks.
        replies += 200 to """{"banks":[{"id":"b0","name":"Old"},{"id":"b1","name":"Real","environment":"production"}],"unfinished":[],"expired":[]}"""
        assertEquals(listOf(ServerBank("b0", "Old")), repository.banks().banks)
    }

    @Test
    fun startsLinksAndSignIns() = runBlocking {
        replies += 200 to """{"linkToken":"link-1"}"""
        replies += 200 to """{"linkToken":"link-2"}"""
        assertEquals("link-1", repository.startLink(LinkKind.BROKERAGE))
        assertEquals("link-2", repository.startSignIn("b1"))
        assertEquals(listOf("POST /plaid/link-token HTTP/1.1", "POST /plaid/banks/b1/link-token HTTP/1.1"), requests.map { it.line })
        assertEquals("brokerage", JSONObject(requests[0].body)["kind"])
        assertEquals("app.id", JSONObject(requests[1].body)["packageName"])
    }

    @Test
    fun aFinishedLinkIsForgottenOnlyOnceTheServerHasIt() = runBlocking {
        replies += linked
        repository.finishLink("public-1", "My Bank")
        assertEquals("public-1", JSONObject(requests.single().body)["publicToken"])
        assertTrue(state.pending.isEmpty())
        assertTrue(state.sandboxDone)
        assertTrue(state.banks.isEmpty()) // The phone never holds the bank itself.
    }

    @Test
    fun keepsALinkTheServerMayNotHave() {
        for (reply in listOf(503 to """{"error":"try_again"}""", 401 to """{"error":"signed_out"}""", 500 to "<html>")) {
            state = state.copy(pending = emptyList())
            replies += reply
            failure(ServiceException::class.java) { repository.finishLink("public-1", "My Bank") }
            assertEquals("$reply", listOf("public-1"), state.pending.map { it.publicToken })
        }
        session = null
        assertEquals(SIGN_IN_AGAIN, failure(ServiceException::class.java) { repository.finishPending() })
        fake.close()
        session = "session"
        assertTrue(failure(ServiceException::class.java) { repository.finishPending() }.contains("reach your server"))
        assertEquals(1, state.pending.size)
        assertFalse(state.sandboxDone)
    }

    @Test
    fun leavesRetryingToTheServerOnceItHasTheLink() {
        replies += 502 to """{"error":"plaid_error","code":"INVALID_PUBLIC_TOKEN"}"""
        failure(PlaidException::class.java) { repository.finishLink("public-1", "My Bank") }
        assertTrue(state.pending.isEmpty())
        replies += 409 to """{"error":"no_keys"}"""
        failure(ServiceException::class.java) { repository.finishLink("public-2", "My Bank") }
        assertTrue(state.pending.isEmpty())
    }

    @Test
    fun neverSendsAPhoneLinkToTheServer() = runBlocking {
        val real = PendingLink("public-real", "Real", PlaidEnvironment.PRODUCTION)
        state = state.copy(pending = listOf(real, PendingLink("public-1", "Fake", PlaidEnvironment.SANDBOX, onServer = true)))
        replies += linked
        repository.finishPending()
        assertEquals("public-1", JSONObject(requests.single().body)["publicToken"])
        assertEquals(listOf(real), state.pending)
    }

    @Test
    fun listsBanks() = runBlocking {
        replies += 200 to """{"banks":[{"id":"b1","name":"One"}],"unfinished":["Two"],"expired":["Three"]}"""
        val list = repository.banks()
        assertEquals(listOf(ServerBank("b1", "One")), list.banks)
        assertEquals(listOf("Two"), list.unfinished)
        assertEquals(listOf("Three"), list.expired)
    }

    @Test
    fun loadsABank() = runBlocking {
        replies += 200 to """{
            "accounts":[{"account_id":"a","name":"Checking","mask":"0000","type":"depository","balances":{"current":110.5,"iso_currency_code":"USD"}}],
            "transactions":[{"transaction_id":"t","account_id":"a","date":"2026-12-01","name":"Coffee","amount":4.5,"iso_currency_code":"USD","pending":false}],
            "holdings":[{"security_id":"s","quantity":2,"institution_value":20,"iso_currency_code":"USD"}],
            "securities":[{"security_id":"s","name":"Fund","ticker_symbol":"FND"}],
            "errors":["PRODUCT_NOT_READY","SOMETHING_NEW"],"needsSignIn":true}"""
        val data = repository.load("b1")
        assertEquals("GET /plaid/banks/b1 HTTP/1.1", requests.single().line)
        assertEquals(110.5, data.accounts.single().balance!!, 0.0)
        assertEquals("Coffee", data.transactions.single().name)
        assertEquals("FND", data.holdings.single().ticker)
        assertTrue(data.needsSignIn)
        assertTrue(data.problems[0].contains("still collecting"))
        assertTrue(data.problems[1].contains("SOMETHING_NEW"))
    }

    @Test
    fun oneBankFailingIsShownOnItsOwnCard() = runBlocking {
        for (reply in listOf(503 to "{}", 401 to """{"error":"signed_out"}""", 502 to """{"error":"plaid_error","code":"HTTP_500"}""", 200 to "<html>", 200 to "{}")) {
            replies += reply
            val data = repository.load("b1")
            assertEquals("$reply", 1, data.problems.size)
            assertTrue(data.accounts.isEmpty())
        }
    }

    @Test
    fun removesABank() {
        replies += 200 to """{"ok":true}"""
        runBlocking { repository.remove("b1") }
        assertEquals("DELETE /plaid/banks/b1 HTTP/1.1", requests.single().line)
        replies += 502 to """{"error":"plaid_error","code":"INTERNAL_SERVER_ERROR"}"""
        failure(PlaidException::class.java) { repository.remove("b1") }
    }

    @Test
    fun explainsWhatToDo() {
        replies += 400 to """{"error":"invalid_keys"}"""
        assertTrue(failure(PlaidException::class.java) { repository.saveKeys(state.clientId, state.sandboxSecret) }.contains("didn't accept your keys"))
        replies += 409 to """{"error":"no_keys"}"""
        assertTrue(failure(ServiceException::class.java) { repository.startLink(LinkKind.BANK) }.contains("off and on again"))
        replies += 401 to """{"error":"signed_out"}"""
        assertEquals(SIGN_IN_AGAIN, failure(ServiceException::class.java) { repository.banks() })
        replies += 502 to """{"error":"plaid_error","code":"INVALID_FIELD"}"""
        assertTrue(failure(ServiceException::class.java) { repository.startLink(LinkKind.BANK) }.contains("add app.id"))
    }

    @Test
    fun remembersTheServersKeysAndItsLinks() {
        val saved = state.copy(userId = "u", serverKeys = setOf(PlaidEnvironment.SANDBOX), pending = listOf(PendingLink("p", "Bank", PlaidEnvironment.SANDBOX, onServer = true)))
        assertEquals(saved, financeState(saved.toJson()))
        // Saved by a version from before the server existed.
        val old = JSONObject(saved.toJson()).apply {
            remove("server_keys")
            getJSONArray("pending").getJSONObject(0).remove("on_server")
        }
        val read = financeState(old.toString())
        assertTrue(read.serverKeys.isEmpty())
        assertFalse(read.pending.single().onServer)
    }

    @Test
    fun saysWhichKeysTheServerHas() = runBlocking {
        replies += 200 to """{"sandbox":true,"production":false}"""
        assertEquals(setOf(PlaidEnvironment.SANDBOX), repository.savedKeys())
        assertEquals("GET /plaid/keys HTTP/1.1", requests.single().line)
    }

    @Test
    fun restoresABackupToTheServer() = runBlocking {
        val real = ServerFinanceRepository("app.id", { session }, { change -> change(state).also { state = it } }, fake.address, PlaidEnvironment.PRODUCTION)
        val banks = listOf(
            LinkedBank("i1", "Real Bank", "access-production-one", PlaidEnvironment.PRODUCTION),
            LinkedBank("i2", "Fake Bank", "access-sandbox-two", PlaidEnvironment.SANDBOX)
        )
        replies += 200 to """{"used":4}"""
        replies += 200 to """{"id":"s1"}"""
        replies += 200 to """{"id":"s2"}"""
        assertEquals(2, restoreToServer(TokenBackup(banks, 4)) { if (it == PlaidEnvironment.PRODUCTION) real else repository })
        assertEquals(listOf("POST /plaid/real-links", "POST /plaid/banks/import", "POST /plaid/banks/import"), requests.map { it.line.removeSuffix(" HTTP/1.1") })
        assertEquals("access-sandbox-two", JSONObject(requests[2].body)["accessToken"])
    }
}
