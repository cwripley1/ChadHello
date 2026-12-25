package io.github.cwripley1.chadhello.botany

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: the Botany tab, signed in with a fake session, against a fake server. */
@RunWith(AndroidJUnit4::class)
class BotanyScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val server = FakeChadHelloServer()

    @After
    fun close() = server.close()

    private fun openBotany() {
        signedInWithSession()
        compose.openApp(server = server)
        compose.onNode(hasText("Botany") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
    }

    @Test
    fun withBothKeysOnTheServerItAsksForPhotos() {
        FakeServerReplies.everythingSetUp(server)
        openBotany()
        compose.waitForText("Choose photos").assertIsDisplayed()
        compose.onNodeWithText("Remove Claude key from your server").assertDoesNotExist()
    }

    @Test
    fun aNewAccountAsksForKeys() {
        FakeServerReplies.nothingSetUp(server)
        openBotany()
        compose.waitForText("Add your Pl@ntNet key").assertIsDisplayed()
    }

    @Test
    fun saysWhenTheServerIsDown() {
        FakeServerReplies.broken(server)
        openBotany()
        compose.waitForShown("Your server is having trouble", substring = true)
    }

    @Test
    fun signedOutItAsksToSignIn() {
        compose.openApp(server = server)
        compose.waitForText("Skip for now").performClick()
        compose.onNode(hasText("Botany") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        compose.waitForShown("Sign in with Google on the Homes tab to use this", substring = true)
    }
}
