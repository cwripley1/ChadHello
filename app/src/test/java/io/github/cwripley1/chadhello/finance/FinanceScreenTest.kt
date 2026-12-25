package io.github.cwripley1.chadhello.finance

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cwripley1.chadhello.shared.FakeChadHelloServer
import io.github.cwripley1.chadhello.shared.FakeServerReplies
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInWithSession
import io.github.cwripley1.chadhello.shared.waitForShown
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: the Finance tab, signed in with a fake session, against a fake server with a fake bank. */
@RunWith(AndroidJUnit4::class)
class FinanceScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val server = FakeChadHelloServer()

    @After
    fun close() {
        relockFinance()
        server.close()
    }

    private fun openFinance() {
        signedInWithSession()
        compose.openApp(server = server)
        compose.onNode(hasText("Finance") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
    }

    @Test
    fun showsTheFakeBankAndItsTotal() {
        FakeServerReplies.everythingSetUp(server)
        FinanceLock.unlock()
        openFinance()
        compose.waitForText(FakeServerReplies.BANK_NAME).assertIsDisplayed()
        compose.waitForText("Test mode: all of this is fake").assertIsDisplayed()
        compose.waitForText("2 accounts")
        assertEquals(emptyList<String>(), server.unanswered)
    }

    @Test
    fun aBankShowsOneNetTotalUntilTapped() {
        FakeServerReplies.bankWithCard(server)
        FinanceLock.unlock()
        openFinance()
        compose.waitForText("3 accounts")
        // 8,120.50 + 5,600.00 - 1,240.30 owed on the card
        compose.onAllNodesWithText("$12,480.20").assertCountEquals(2)
        compose.onNodeWithText("Checking ••0000").assertDoesNotExist()
        compose.onNodeWithText(FakeServerReplies.BANK_NAME).performClick()
        compose.waitForText("Checking ••0000").assertIsDisplayed()
        compose.onNodeWithText("$8,120.50").assertIsDisplayed()
        compose.onNodeWithText("Credit card · owed").assertIsDisplayed()
        compose.onNodeWithText("−$1,240.30").assertIsDisplayed()
        compose.onNodeWithText(FakeServerReplies.BANK_NAME).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Checking ••0000").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun aBankThatNeedsSignInSaysSo() {
        FakeServerReplies.bankWithCard(server, signIn = true)
        FinanceLock.unlock()
        openFinance()
        compose.waitForText("Sign in again").assertIsDisplayed()
    }

    @Test
    fun thePlusButtonOpensTheSheet() {
        FakeServerReplies.everythingSetUp(server)
        FinanceLock.unlock()
        openFinance()
        compose.waitForText("2 accounts")
        compose.onNodeWithText("Add", useUnmergedTree = true).performClick()
        compose.waitForText("Bank or card").assertIsDisplayed()
        compose.onNodeWithText("Test mode: log in to a fake bank", substring = true).assertIsDisplayed()
    }

    @Test
    fun locksBanksUntilUnlocked() {
        FakeServerReplies.everythingSetUp(server)
        openFinance()
        compose.waitForText("Your accounts are locked.").assertIsDisplayed()
        compose.waitForText("Unlock").assertIsDisplayed()
    }

    @Test
    fun aNewAccountStartsSetup() {
        FakeServerReplies.nothingSetUp(server)
        openFinance()
        compose.waitForText("All your accounts in one place. The app can't move money.").assertIsDisplayed()
        compose.onNodeWithText("Step 1 of 5").assertDoesNotExist()
        compose.waitForText("Add a bank").performClick()
        compose.waitForText("Bank or card").performClick()
        compose.waitForText("Step 1 of 5").assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
        compose.waitForText("Add a bank").assertIsDisplayed()
    }

    @Test
    fun saysWhenTheServerIsDown() {
        FakeServerReplies.broken(server)
        openFinance()
        compose.waitForShown("Your server is having trouble", substring = true)
    }
}

/** Puts [FinanceLock] back as a new launch has it, because it outlives each test. */
fun relockFinance() {
    FinanceLock.left(0)
    FinanceLock.returned(Long.MAX_VALUE)
}
