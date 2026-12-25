package io.github.cwripley1.chadhello.homes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInBefore
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A made-up house with one made-up school, so tests never reach a real map or school search. */
val sampleAddress = FoundAddress(
    street = "4021 E Sample Dr",
    area = "Phoenix, AZ 85048",
    links = emptyList(),
    schools = listOf(
        HomeSchool("Elementary", AssignedSchool("Sample Elementary"), rating = 8, nearest = null, stats = SchoolStats(52, 18, false, null))
    )
)

/** Screen tests: the Homes tab's one search field. */
@RunWith(AndroidJUnit4::class)
class HomesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun emptyFieldOffersTheNearestHome() {
        signedInBefore("Test User")
        compose.openApp()
        compose.onNodeWithText("Paste or type an address").assertIsDisplayed()
        compose.onNodeWithContentDescription("Find nearest home").assertIsDisplayed()
        compose.onNodeWithContentDescription("Look up address").assertDoesNotExist()
    }

    @Test
    fun theNotesOpenFromOneLine() {
        signedInBefore("Test User")
        compose.openApp()
        compose.onNodeWithText("When you tap the location button", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Where your address is sent").performClick()
        compose.onNodeWithText("When you tap the location button", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Typing an address works anywhere in the US", substring = true).assertIsDisplayed()
    }

    @Test
    fun typingSwapsTheButtonForLookUpAndClear() {
        signedInBefore("Test User")
        compose.openApp()
        compose.onNodeWithText("Paste or type an address").performTextInput("4021 E Sample Dr")
        compose.onNodeWithContentDescription("Look up address").assertIsDisplayed()
        compose.onNodeWithContentDescription("Find nearest home").assertDoesNotExist()
        compose.onNodeWithContentDescription("Clear").performClick()
        compose.onNodeWithContentDescription("Find nearest home").assertIsDisplayed()
    }

    @Test
    fun lookingUpShowsTheHouseAndItsSchools() {
        val asked = mutableListOf<String>()
        signedInBefore("Test User")
        compose.openApp(addresses = { _, typed -> asked += typed; sampleAddress })
        compose.onNodeWithText("Paste or type an address").performTextInput("4021 E Sample Dr")
        compose.onNodeWithContentDescription("Look up address").performClick()
        compose.waitForText("Phoenix, AZ 85048").assertIsDisplayed()
        compose.onNodeWithText("Sample Elementary").assertIsDisplayed()
        assertEquals(listOf("4021 E Sample Dr"), asked)
    }

    @Test
    fun aHouseThatIsNotFoundSaysWhatToInclude() {
        signedInBefore("Test User")
        compose.openApp()
        compose.onNodeWithText("Paste or type an address").performTextInput("nowhere")
        compose.onNodeWithContentDescription("Look up address").performClick()
        compose.waitForText("Couldn't find that house", substring = true).assertIsDisplayed()
    }
}
