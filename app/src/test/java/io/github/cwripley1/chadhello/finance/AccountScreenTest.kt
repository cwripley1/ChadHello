package io.github.cwripley1.chadhello.finance

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cwripley1.chadhello.shared.FakeChadHelloServer
import io.github.cwripley1.chadhello.shared.FakeServerReplies
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInWithSession
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: each account's own screen, with its holdings and activity, against a fake server with fake accounts. */
@RunWith(AndroidJUnit4::class)
class AccountScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val server = FakeChadHelloServer()

    @Before
    fun open() {
        FakeServerReplies.bankWithInvestments(server)
        FinanceLock.unlock()
        signedInWithSession()
        compose.openApp(server = server)
        compose.onNode(hasText("Finance") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        compose.waitForText("3 accounts")
        compose.onNodeWithText(FakeServerReplies.BANK_NAME).performClick()
    }

    @After
    fun close() {
        relockFinance()
        server.close()
    }

    @Test
    fun aBrokerageOpensOnItsHoldings() {
        compose.waitForText("IRA ••4444").performClick()
        compose.waitForText("Holdings").assertIsDisplayed()
        compose.onNodeWithText("VTI").assertIsDisplayed()
        compose.onNodeWithText("+$2,140.00").assertIsDisplayed()
        compose.onNodeWithText("−$120.00").assertIsDisplayed()
        // 2,140.00 - 120.00 + 0 for the cash
        compose.onNodeWithText("+$2,020.00 over what you paid").assertIsDisplayed()
        compose.onNodeWithText("Activity").performClick()
        compose.waitForText("No activity in the last 30 days.").assertIsDisplayed()
    }

    @Test
    fun aCheckingAccountOpensOnItsActivity() {
        compose.waitForText("Checking ••0000").performClick()
        compose.waitForText("Paycheck").assertIsDisplayed()
        compose.onNodeWithText("2026-12-03, pending").assertIsDisplayed()
        compose.onNodeWithText("+$2,500.00").assertIsDisplayed()
        compose.onNodeWithText("Coffee").assertIsDisplayed()
        compose.onNodeWithText("Holdings").assertDoesNotExist()
    }

    @Test
    fun aCardShowsWhatsOwed() {
        compose.waitForText("Credit card ••3333").performClick()
        compose.waitForText("${FakeServerReplies.BANK_NAME} · Credit card · owed").assertIsDisplayed()
        compose.onNodeWithText("−$1,240.30").assertIsDisplayed()
    }

    @Test
    fun backReturnsToTheBanks() {
        compose.waitForText("IRA ••4444").performClick()
        compose.waitForText("Holdings")
        compose.onNodeWithContentDescription("Back to banks").performClick()
        compose.waitForText("Net worth").assertIsDisplayed()
    }
}
