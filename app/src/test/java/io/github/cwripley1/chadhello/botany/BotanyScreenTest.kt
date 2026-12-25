package io.github.cwripley1.chadhello.botany

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cwripley1.chadhello.shared.FakeChadHelloServer
import io.github.cwripley1.chadhello.shared.FakeServerReplies
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.samplePlantPhoto
import io.github.cwripley1.chadhello.shared.signedInWithSession
import io.github.cwripley1.chadhello.shared.waitForShown
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.After
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.cwripley1.chadhello.shared.PickedPhotos
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** Screen tests: the Botany tab, signed in with a fake session, against a fake server. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Opens a real JPEG.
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
        compose.onNodeWithText("Take a photo").assertIsDisplayed()
        compose.onNodeWithText("Remove Claude key from your server").assertDoesNotExist()
    }

    @Test
    fun aNewAccountAsksForKeys() {
        FakeServerReplies.nothingSetUp(server)
        openBotany()
        compose.waitForText("What plant is this?").assertIsDisplayed()
        compose.onNodeWithText("Add your Pl@ntNet key").assertDoesNotExist()
        compose.waitForText("Add a key").performClick()
        compose.waitForText("Add your Pl@ntNet key").assertIsDisplayed()
    }

    @Test
    fun theNotesOpenFromOneLineEach() {
        FakeServerReplies.everythingSetUp(server)
        openBotany()
        compose.waitForText("Choose photos")
        compose.onNodeWithText("The underside of a leaf", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Which photos work best").performClick()
        compose.waitForText("The underside of a leaf", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Sends the photos you take or choose", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Where your photos are sent").performClick()
        compose.waitForText("Sends the photos you take or choose", substring = true).assertIsDisplayed()
    }

    @Test
    fun withOneKeyItOffersTheOther() {
        FakeServerReplies.everythingSetUp(server)
        server["GET /botany/keys"] = 200 to """{"plantnet":true,"claude":false}"""
        openBotany()
        compose.waitForText("Choose photos")
        compose.waitForText("Add your Claude key too").performClick()
        compose.waitForText("Add your Claude key").assertIsDisplayed()
    }

    @Test
    fun identifiesAPlantFromAPhoto() {
        FakeServerReplies.plantNetOnly(server)
        signedInWithSession()
        compose.openApp(server = server, photos = listOf(samplePlantPhoto()))
        compose.onNode(hasText("Botany") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        compose.waitForText("Choose photos").performClick()
        compose.waitForText("Pl@ntNet's closest matches").assertIsDisplayed()
        compose.waitForText("Desert marigold", substring = true).assertExists()
        compose.onNodeWithText("Share PDF report").assertExists()
        assertTrue(server.requests.contains("POST /botany/plantnet"))
    }

    private fun openBotanyWithCamera(): PickedPhotos {
        signedInWithSession()
        val camera = compose.openApp(server = server, photos = listOf(samplePlantPhoto()))!!
        compose.onNode(hasText("Botany") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        return camera
    }

    private fun cameraFiles() =
        File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "camera").listFiles().orEmpty().toList()

    @Test
    fun takesAPhotoWithTheCameraAndIdentifiesIt() {
        FakeServerReplies.plantNetOnly(server)
        val camera = openBotanyWithCamera()
        compose.waitForText("Take a photo").performClick()
        compose.waitForText("1 of 5 photos taken").assertIsDisplayed()
        assertEquals(1, camera.cameraOpened)
        assertEquals(1, cameraFiles().size)
        compose.onNodeWithText("Identify plant").performClick()
        compose.waitForText("Pl@ntNet's closest matches").assertIsDisplayed()
        compose.waitForText("Desert marigold", substring = true).assertExists()
        compose.onNodeWithText("Your photos (1)").assertExists()
        assertTrue(server.requests.contains("POST /botany/plantnet"))
        // Only the smaller copy was sent, so the camera's full-size photo is gone.
        assertEquals(emptyList<File>(), cameraFiles())
    }

    @Test
    fun takesUpToFivePhotosOfOnePlant() {
        FakeServerReplies.plantNetOnly(server)
        openBotanyWithCamera()
        compose.waitForText("Take a photo").performClick()
        repeat(4) { compose.waitForText("Take another").performClick() }
        compose.waitForText("5 of 5 photos taken").assertIsDisplayed()
        compose.onNodeWithText("Take another").assertDoesNotExist()
        compose.onNodeWithText("Identify plant").performClick()
        compose.waitForText("Your photos (5)").assertExists()
    }

    @Test
    fun startingOverDeletesTheTakenPhotos() {
        FakeServerReplies.plantNetOnly(server)
        openBotanyWithCamera()
        compose.waitForText("Take a photo").performClick()
        compose.waitForText("Take another").performClick()
        compose.waitForText("2 of 5 photos taken")
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Taken photo 2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Start over").performClick()
        compose.waitForText("Choose photos").assertIsDisplayed()
        assertEquals(emptyList<File>(), cameraFiles())
        assertTrue("POST /botany/plantnet" !in server.requests)
    }

    @Test
    fun withClaudeTheCameraStillOpensWhenLocationIsOff() {
        FakeServerReplies.everythingSetUp(server)
        val camera = openBotanyWithCamera()
        compose.waitForText("Take a photo").performClick()
        compose.waitForText("1 of 5 photos taken").assertIsDisplayed()
        assertEquals(1, camera.cameraOpened)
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
