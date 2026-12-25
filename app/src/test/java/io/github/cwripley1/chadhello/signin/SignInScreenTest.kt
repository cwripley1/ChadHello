package io.github.cwripley1.chadhello.signin

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cwripley1.chadhello.shared.FakeGoogleAccount
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.signedInBefore
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screen tests: the sign-in screen and what signing in, skipping and signing out show. Google is always faked. */
@RunWith(AndroidJUnit4::class)
class SignInScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun opensOnTheSignInScreen() {
        compose.openApp()
        compose.onNodeWithText("Welcome to ChadHello").assertIsDisplayed()
        compose.onNodeWithText("Sign in with Google").assertIsDisplayed()
        compose.onNodeWithText("Skip for now").assertIsDisplayed()
    }

    @Test
    fun skippingOpensHomesSignedOut() {
        compose.openApp()
        compose.onNodeWithText("Skip for now").performClick()
        compose.onNodeWithText("Hello!").assertIsDisplayed()
        compose.onNodeWithText("Sign in with Google").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Not signed in").assertIsDisplayed()
        compose.onNodeWithText("Sign out").assertDoesNotExist()
    }

    @Test
    fun theFakeAccountSignsIn() {
        val google = FakeGoogleAccount("Test User")
        compose.openApp(google)
        compose.onNodeWithText("Sign in with Google").performClick()
        compose.waitForText("Hello Test User!").assertIsDisplayed()
        compose.onNodeWithText("Sign in with Google").assertDoesNotExist()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Sign out").assertIsDisplayed()
        assertEquals(1, google.signIns)
    }

    @Test
    fun signingInFromHomesAfterSkipping() {
        compose.openApp()
        compose.onNodeWithText("Skip for now").performClick()
        compose.onNodeWithText("Sign in with Google").performClick()
        compose.waitForText("Hello Test User!").assertIsDisplayed()
    }

    @Test
    fun signingOutGoesBackToTheSignInScreen() {
        val google = FakeGoogleAccount()
        compose.openApp(google)
        compose.onNodeWithText("Sign in with Google").performClick()
        compose.waitForText("Hello Test User!")
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForText("Sign out").performClick()
        compose.waitForText("Welcome to ChadHello").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 5_000) { google.signOuts == 1 }
        assertEquals(1, google.signOuts)
    }

    @Test
    fun anEarlierSignInOpensStraightOnHomes() {
        signedInBefore("Sam")
        compose.openApp()
        compose.onNodeWithText("Hello Sam!").assertIsDisplayed()
        compose.onNodeWithText("Welcome to ChadHello").assertDoesNotExist()
    }

    @Test
    fun anExpiredSessionAsksToSignInAgain() {
        signedInBefore("Sam", sessionExpiresAt = 1)
        compose.openApp()
        compose.onNodeWithText("Your sign-in has expired. Please sign in again.").assertIsDisplayed()
        compose.onNodeWithText("Sign in with Google").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Your sign-in has expired").assertIsDisplayed()
        compose.onNodeWithText("Sign out").assertIsDisplayed()
    }
}
