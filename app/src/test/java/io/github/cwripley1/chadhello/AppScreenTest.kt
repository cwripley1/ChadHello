package io.github.cwripley1.chadhello

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInBefore
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: the three tabs, opened with the fake signed-in account. */
@RunWith(AndroidJUnit4::class)
class AppScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun open() {
        signedInBefore("Test User")
        compose.openApp()
    }

    /** The tab in the bottom bar, not the section's heading of the same name. */
    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    @Test
    fun opensOnHomes() {
        tab("Homes").assertIsSelected()
        compose.onNodeWithText("Hello Test User!").assertIsDisplayed()
    }

    @Test
    fun tabsSwitchSections() {
        tab("Botany").performClick()
        tab("Botany").assertIsSelected()
        compose.waitForText("Find out what a plant is", substring = true).assertIsDisplayed()

        tab("Finance").performClick()
        tab("Finance").assertIsSelected()
        compose.waitForText("All your accounts in one place. The app can't move money.").assertIsDisplayed()

        tab("Homes").performClick()
        compose.onNodeWithText("Hello Test User!").assertIsDisplayed()
    }
}
