package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.ServiceException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceTest {
    private val bank = LinkedBank("item1", "Test Bank", "access-token-1", PlaidEnvironment.PRODUCTION)
    private val link = PendingLink("public-1", "Test Bank", PlaidEnvironment.PRODUCTION)
    private fun account(type: String, balance: Double?, currency: String = "USD") = Account("a", "Name", "", type, balance, currency)

    @Test
    fun setupGoesInOrder() {
        var state = FinanceState()
        assertEquals(SetupStep.ACCOUNT, setupStep(state))
        state = state.copy(hasAccount = true)
        assertEquals(SetupStep.KEYS, setupStep(state))
        state = state.copy(serverKeys = setOf(PlaidEnvironment.SANDBOX))
        assertEquals(SetupStep.PACKAGE, setupStep(state))
        state = state.copy(packageReady = true)
        assertEquals(SetupStep.SANDBOX, setupStep(state))
        state = state.copy(sandboxDone = true)
        assertEquals(SetupStep.PRODUCTION, setupStep(state))
        assertEquals(SetupStep.DONE, setupStep(state.copy(serverKeys = PlaidEnvironment.entries.toSet())))
        // An old copy on the phone counts too, until it moves to the server.
        assertEquals(SetupStep.DONE, setupStep(state.copy(productionSecret = "p")))
    }

    @Test
    fun knowsWhatTheServerHolds() {
        val old = FinanceState(sandboxSecret = "s", banks = listOf(bank))
        assertTrue(old.hasPhoneCopy(PlaidEnvironment.SANDBOX))
        assertTrue(old.hasPhoneCopy(PlaidEnvironment.PRODUCTION))
        assertFalse(FinanceState(serverKeys = PlaidEnvironment.entries.toSet()).hasPhoneCopy(PlaidEnvironment.PRODUCTION))
        assertTrue(FinanceState(pending = listOf(link)).hasPhoneCopy(PlaidEnvironment.PRODUCTION))
        assertFalse(FinanceState(pending = listOf(link.copy(onServer = true))).hasPhoneCopy(PlaidEnvironment.PRODUCTION))
    }

    @Test
    fun readsWhatAnOlderVersionSaved() {
        // Before this version: secrets on the phone, and test banks on the server behind a switch.
        val old = """{"user_id":"u","has_account":true,"client_id":"id","sandbox_secret":"s","production_secret":"",
            "package_ready":true,"sandbox_done":true,"environment":"SANDBOX","banks":[],"pending":[],"production_links":2,
            "backed_up":true,"use_server":true,"moved":["PRODUCTION"]}"""
        val state = financeState(old)
        assertEquals("s", state.sandboxSecret)
        assertEquals(setOf(PlaidEnvironment.SANDBOX), state.serverKeys)
        assertEquals(setOf(PlaidEnvironment.PRODUCTION), state.moved)
        assertEquals(2, state.productionLinks)
    }

    @Test
    fun savedStateComesBackTheSame() {
        val state = FinanceState("u", true, "id", "s", "p", true, true, PlaidEnvironment.PRODUCTION, listOf(bank), listOf(link), 3, setOf(PlaidEnvironment.SANDBOX))
        assertEquals(state, financeState(state.toJson()))
    }

    @Test
    fun countsRealLinksOnly() {
        assertEquals(1, FinanceState().withPending(link).productionLinks)
        assertEquals(0, FinanceState().withPending(link.copy(environment = PlaidEnvironment.SANDBOX)).productionLinks)
    }

    @Test
    fun printingNeverShowsSecrets() {
        val text = "${FinanceState(sandboxSecret = "hidden", banks = listOf(bank))} $bank $link"
        listOf("hidden", "access-token-1", "public-1").forEach { assertFalse(it in text) }
    }

    @Test
    fun totalSubtractsDebtAndKeepsCurrenciesApart() = assertEquals(
        mapOf("USD" to 650.0, "CAD" to 20.0),
        netWorth(listOf(account("depository", 500.0), account("investment", 300.0), account("credit", 100.0), account("loan", 50.0), account("depository", null), account("depository", 20.0, "CAD")))
    )

    @Test
    fun writesMoney() {
        assertEquals("$1,234.50", money(1234.5, "USD"))
        assertEquals("2 DOGE", money(2.0, "DOGE"))
        val spent = Transaction("t", "a", "2026-01-02", "Shop", 12.0, "USD", false)
        assertEquals("-$12.00", signedMoney(spent))
        assertEquals("+$12.00", signedMoney(spent.copy(amount = -12.0)))
    }

    @Test
    fun spotsWrongKeys() {
        assertNull(plaidKeyProblem("client_id", "0123456789abcdef01234567"))
        assertNotNull(plaidKeyProblem("client_id", "access-sandbox-0123456789abcdef"))
        assertNotNull(plaidKeyProblem("client_id", "short"))
    }

    @Test
    fun readsAccountsWithNulls() {
        val reply = JSONObject(
            """{"accounts":[{"account_id":"a","name":"Checking","mask":null,"type":"depository",
            "balances":{"current":null,"available":10.5,"iso_currency_code":null,"unofficial_currency_code":"BTC"}}]}"""
        )
        assertEquals(listOf(Account("a", "Checking", "", "depository", 10.5, "BTC")), parseAccounts(reply))
    }

    @Test
    fun readsTransactions() {
        val reply = JSONObject(
            """{"transactions":[{"transaction_id":"t","account_id":"a","date":"2026-01-02","name":"SHOP 1","merchant_name":null,
            "amount":3,"iso_currency_code":"USD","pending":true}]}"""
        )
        assertEquals(listOf(Transaction("t", "a", "2026-01-02", "SHOP 1", 3.0, "USD", true)), parseTransactions(reply))
    }

    @Test
    fun readsHoldingsBiggestFirst() {
        val reply = JSONObject(
            """{"securities":[{"security_id":"s1","name":"Fund","ticker_symbol":"FND"},{"security_id":"s2","name":null,"ticker_symbol":null}],
            "holdings":[{"security_id":"s2","quantity":1,"institution_value":5,"cost_basis":null,"iso_currency_code":"USD"},
            {"security_id":"s1","quantity":2.5,"institution_value":50,"cost_basis":40,"iso_currency_code":"USD"}]}"""
        )
        assertEquals(
            listOf(Holding("Fund", "FND", 2.5, 50.0, 40.0, "USD"), Holding("Unnamed holding", "", 1.0, 5.0, null, "USD")),
            parseHoldings(reply)
        )
        assertThrows(ServiceException::class.java) { parseHoldings(JSONObject("{}")) }
    }

    @Test
    fun explainsErrors() {
        val error = plaidError(400, """{"error_code":"INVALID_FIELD","error_message":"bad package","display_message":null}""") as PlaidException
        assertEquals("INVALID_FIELD", error.code)
        assertTrue("bad package" in error.message.orEmpty())
        assertTrue("trouble" in plaidError(502, "<html>").message.orEmpty())
    }

    @Test
    fun backupNeedsItsPassword() {
        val backup = TokenBackup(listOf(bank), 4)
        val file = writeBackup(backup, "correct horse", iterations = 1000)
        assertFalse("access-token-1" in file || "Test Bank" in file)
        assertEquals(backup, readBackup(file, "correct horse"))
        assertThrows(ServiceException::class.java) { readBackup(file, "wrong") }
        assertThrows(ServiceException::class.java) { readBackup("{}", "correct horse") }
        assertThrows(ServiceException::class.java) { readBackup("not json", "correct horse") }
    }

    @Test
    fun locksAfterBeingAway() {
        FinanceLock.unlock()
        FinanceLock.left(0)
        FinanceLock.returned(60_000)
        assertTrue(FinanceLock.unlocked)
        FinanceLock.left(0)
        FinanceLock.returned(121_000)
        assertFalse(FinanceLock.unlocked)
    }
}
