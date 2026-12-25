package io.github.cwripley1.chadhello

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.cwripley1.chadhello.homes.sampleAddress
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInBefore
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot tests: a picture of each screen, light and dark, kept in src/test/screenshots.
 * Checks fail when a screen no longer matches its picture. app/README.md says how to re-record them.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    // Ignores differences under 0.1% of pixels, from how text is drawn on different computers. A changed word is more than that.
    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.001f))

    private fun capture(name: String, dark: Boolean) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${name}_${if (dark) "dark" else "light"}.png", options)
    }

    private fun theme(dark: Boolean) {
        if (dark) RuntimeEnvironment.setQualifiers("+night")
    }

    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun signInScreen(dark: Boolean) {
        theme(dark)
        compose.openApp()
        compose.waitForText("Welcome to ChadHello")
        capture("sign_in", dark)
    }

    private fun homesSignedOut(dark: Boolean) {
        theme(dark)
        compose.openApp()
        compose.onNodeWithText("Skip for now").performClick()
        compose.waitForText("Hello!")
        capture("homes_signed_out", dark)
    }

    private fun homesSignedIn(dark: Boolean) {
        theme(dark)
        signedInBefore("Test User")
        compose.openApp()
        compose.waitForText("Hello Test User!")
        capture("homes_signed_in", dark)
    }

    private fun botany(dark: Boolean) {
        theme(dark)
        signedInBefore("Test User")
        compose.openApp()
        tab("Botany").performClick()
        compose.waitForText("Find out what a plant is", substring = true)
        capture("botany", dark)
    }

    private fun finance(dark: Boolean) {
        theme(dark)
        signedInBefore("Test User")
        compose.openApp()
        tab("Finance").performClick()
        compose.waitForText("All your accounts in one place. The app can't move money.")
        capture("finance", dark)
    }

    private fun settings(dark: Boolean, signedIn: Boolean) {
        theme(dark)
        if (signedIn) signedInBefore("Test User")
        compose.openApp()
        if (!signedIn) compose.onNodeWithText("Skip for now").performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForText(if (signedIn) "Sign out" else "Not signed in")
        capture(if (signedIn) "settings_signed_in" else "settings_signed_out", dark)
    }

    private fun homesTyping(dark: Boolean) {
        theme(dark)
        signedInBefore("Test User")
        compose.openApp()
        compose.onNodeWithText("Paste or type an address").performTextInput("4021 E Sample Dr")
        capture("homes_typing", dark)
    }

    private fun homesResult(dark: Boolean) {
        theme(dark)
        signedInBefore("Test User")
        compose.openApp(addresses = { _, _ -> sampleAddress })
        compose.onNodeWithText("Paste or type an address").performTextInput("4021 E Sample Dr")
        compose.onNodeWithContentDescription("Look up address").performClick()
        compose.waitForText("Sample Elementary")
        capture("homes_result", dark)
    }

    @Test fun signInLight() = signInScreen(dark = false)
    @Test fun signInDark() = signInScreen(dark = true)
    @Test fun homesSignedOutLight() = homesSignedOut(dark = false)
    @Test fun homesSignedOutDark() = homesSignedOut(dark = true)
    @Test fun homesSignedInLight() = homesSignedIn(dark = false)
    @Test fun homesSignedInDark() = homesSignedIn(dark = true)
    @Test fun botanyLight() = botany(dark = false)
    @Test fun botanyDark() = botany(dark = true)
    @Test fun financeLight() = finance(dark = false)
    @Test fun financeDark() = finance(dark = true)
    @Test fun homesTypingLight() = homesTyping(dark = false)
    @Test fun homesTypingDark() = homesTyping(dark = true)
    @Test fun homesResultLight() = homesResult(dark = false)
    @Test fun homesResultDark() = homesResult(dark = true)
    @Test fun settingsSignedInLight() = settings(dark = false, signedIn = true)
    @Test fun settingsSignedInDark() = settings(dark = true, signedIn = true)
    @Test fun settingsSignedOutLight() = settings(dark = false, signedIn = false)
    @Test fun settingsSignedOutDark() = settings(dark = true, signedIn = false)
}
