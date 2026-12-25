package io.github.cwripley1.chadhello.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cwripley1.chadhello.finance.FinanceLock
import io.github.cwripley1.chadhello.finance.relockFinance
import io.github.cwripley1.chadhello.shared.FakeChadHelloServer
import io.github.cwripley1.chadhello.shared.FakeServerReplies
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInWithSession
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: Connections and Finance's options in Settings, and the plus sheet, against a fake server. */
@RunWith(AndroidJUnit4::class)
class ConnectionsTest {
    @get:Rule
    val compose = createComposeRule()
    private val server = FakeChadHelloServer()

    @After
    fun close() {
        relockFinance()
        server.close()
    }

    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun openSettings() {
        signedInWithSession()
        compose.openApp(server = server)
        // Finance and Botany load from the server while Homes is in view.
        compose.waitForText(FakeServerReplies.BANK_NAME, substring = true)
        compose.onNodeWithContentDescription("Settings").performClick()
    }

    @Test
    fun listsEveryConnectionAndFinanceOptions() {
        FakeServerReplies.everythingSetUp(server)
        FinanceLock.unlock()
        openSettings()
        compose.waitForText("Plaid keys").assertIsDisplayed()
        compose.onNodeWithText("Test banks").assertIsDisplayed()
        compose.onNodeWithText("Fake test bank").assertIsDisplayed()
        compose.onAllNodesWithText("Key saved on your server").assertCountEquals(2)
        compose.onNodeWithText("Restore an old backup").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Erase Finance on this phone").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun removingABankAsksFirst() {
        FakeServerReplies.everythingSetUp(server)
        FinanceLock.unlock()
        openSettings()
        compose.waitForText("Fake test bank")
        compose.onAllNodesWithText("Remove")[0].performClick()
        compose.waitForText("Remove ${FakeServerReplies.BANK_NAME}?").assertIsDisplayed()
        // The test ends with the dialog open: closing it as the test ends can race Robolectric's window teardown.
    }

    @Test
    fun lockedFinanceHidesTheBanks() {
        FakeServerReplies.everythingSetUp(server)
        signedInWithSession()
        compose.openApp(server = server)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForText("Unlock Finance to see them").assertIsDisplayed()
        compose.onNodeWithText(FakeServerReplies.BANK_NAME).assertDoesNotExist()
    }

    @Test
    fun addAConnectionOpensThePlusSheet() {
        FakeServerReplies.nothingSetUp(server)
        signedInWithSession()
        compose.openApp(server = server)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForText("Not added", substring = true)
        compose.onNodeWithText("Add a connection").performClick()
        compose.waitForText("Bank or card").assertIsDisplayed()
        compose.onNodeWithText("Brokerage or retirement").assertIsDisplayed()
        compose.onNodeWithText("Plant ID key").assertIsDisplayed()
    }

    @Test
    fun aPlantKeyOpensBotany() {
        FakeServerReplies.nothingSetUp(server)
        signedInWithSession()
        compose.openApp(server = server)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForText("Add a connection").performClick()
        compose.waitForText("Plant ID key").performClick()
        compose.waitUntil(5_000) { runCatching { tab("Botany").assertIsSelected() }.isSuccess }
        compose.waitForText("Add your Pl@ntNet key").assertIsDisplayed()
    }
}
