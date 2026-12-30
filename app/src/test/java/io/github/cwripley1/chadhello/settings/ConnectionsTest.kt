package io.github.cwripley1.chadhello.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: Connections in Settings, against a fake server. */
@RunWith(AndroidJUnit4::class)
class ConnectionsTest {
    @get:Rule
    val compose = createComposeRule()
    private val server = FakeChadHelloServer()

    @After
    fun close() = server.close()

    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun openSettings() {
        signedInWithSession()
        compose.openApp(server = server)
        compose.onNodeWithContentDescription("Settings").performClick()
    }

    private fun waitForTwo(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 2 }

    @Test
    fun listsBothPlantKeysAndNoBanks() {
        FakeServerReplies.everythingSetUp(server)
        openSettings()
        waitForTwo("Key saved on your server")
        compose.onNodeWithText("Pl@ntNet").assertIsDisplayed()
        compose.onNodeWithText("Claude").assertIsDisplayed()
        // Anything the app asks the server that these replies don't cover, such as banks, would be listed here.
        assertEquals(emptyList<String>(), server.unanswered.toList())
    }

    @Test
    fun addingAPlantKeyOpensBotany() {
        FakeServerReplies.nothingSetUp(server)
        openSettings()
        waitForTwo("Not added")
        compose.onAllNodesWithText("Add")[0].performClick()
        compose.waitUntil(5_000) { runCatching { tab("Botany").assertIsSelected() }.isSuccess }
        compose.waitForText("Add your Pl@ntNet key").assertIsDisplayed()
    }
}
