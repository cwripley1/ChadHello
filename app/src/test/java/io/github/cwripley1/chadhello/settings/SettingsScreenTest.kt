package io.github.cwripley1.chadhello.settings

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
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInBefore
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: the gear on every tab opens Settings, and Back returns to the same tab. */
@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun openAndClose(section: String, shows: String, substring: Boolean = false) {
        tab(section).performClick()
        compose.waitForText(shows, substring = substring)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Account").assertIsDisplayed()
        compose.onNodeWithText("Download link").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText(shows, substring = substring).assertIsDisplayed()
    }

    @Test
    fun gearOpensSettingsFromEveryTab() {
        signedInBefore("Test User")
        compose.openApp()
        openAndClose("Homes", "Hello Test User!")
        openAndClose("Botany", "Find out what a plant is", substring = true)
        openAndClose("Finance", "All your accounts in one place. The app can't move money.")
    }

    @Test
    fun signedInShowsTheAccountAndSignOut() {
        signedInBefore("Test User")
        compose.openApp()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Test User").assertIsDisplayed()
        compose.onNodeWithText("Signed in with Google").assertIsDisplayed()
        compose.onNodeWithText("Sign out").assertIsDisplayed()
    }

    @Test
    fun signedOutOffersSignIn() {
        compose.openApp()
        compose.onNodeWithText("Skip for now").performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Not signed in").assertIsDisplayed()
        compose.onNodeWithText("Sign out").assertDoesNotExist()
    }
}
