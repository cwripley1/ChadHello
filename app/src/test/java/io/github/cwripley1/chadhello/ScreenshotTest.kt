package io.github.cwripley1.chadhello

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.cwripley1.chadhello.finance.FinanceLock
import io.github.cwripley1.chadhello.finance.relockFinance
import io.github.cwripley1.chadhello.shared.FakeChadHelloServer
import io.github.cwripley1.chadhello.shared.FakeServerReplies
import io.github.cwripley1.chadhello.homes.sampleAddress
import io.github.cwripley1.chadhello.shared.openApp
import io.github.cwripley1.chadhello.shared.samplePlantPhoto
import io.github.cwripley1.chadhello.shared.signedInWithSession
import io.github.cwripley1.chadhello.shared.waitForShown
import io.github.cwripley1.chadhello.shared.signedInBefore
import io.github.cwripley1.chadhello.shared.waitForText
import org.junit.After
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

    private val server = FakeChadHelloServer()

    @After
    fun close() {
        relockFinance()
        server.close()
    }

    /** Signed in with a fake session, and a fake server that has both Botany keys and one fake bank. */
    private fun openSetUp(dark: Boolean) {
        theme(dark)
        FakeServerReplies.everythingSetUp(server)
        signedInWithSession("Test User")
        compose.openApp(server = server)
    }

    private fun botany(dark: Boolean) {
        openSetUp(dark)
        tab("Botany").performClick()
        compose.waitForText("Choose photos")
        capture("botany", dark)
    }

    private fun finance(dark: Boolean) {
        FinanceLock.unlock()
        openSetUp(dark)
        tab("Finance").performClick()
        compose.waitForText("2 accounts")
        capture("finance", dark)
    }

    private fun financeOpen(dark: Boolean) {
        theme(dark)
        FakeServerReplies.bankWithCard(server)
        FinanceLock.unlock()
        signedInWithSession("Test User")
        compose.openApp(server = server)
        tab("Finance").performClick()
        compose.waitForText("3 accounts")
        compose.onNodeWithText(FakeServerReplies.BANK_NAME).performClick()
        compose.waitForText("Checking ••0000")
        capture("finance_open", dark)
    }

    private fun account(dark: Boolean, name: String, shows: String, picture: String) {
        theme(dark)
        FakeServerReplies.bankWithInvestments(server)
        FinanceLock.unlock()
        signedInWithSession("Test User")
        compose.openApp(server = server)
        tab("Finance").performClick()
        compose.waitForText("3 accounts")
        compose.onNodeWithText(FakeServerReplies.BANK_NAME).performClick()
        compose.waitForText(name).performClick()
        compose.waitForText(shows)
        capture(picture, dark)
    }

    private fun financeEmpty(dark: Boolean) {
        theme(dark)
        FakeServerReplies.nothingSetUp(server)
        signedInWithSession("Test User")
        compose.openApp(server = server)
        tab("Finance").performClick()
        compose.waitForText("Add a bank")
        capture("finance_empty", dark)
    }

    private fun financeLocked(dark: Boolean) {
        openSetUp(dark)
        tab("Finance").performClick()
        compose.waitForText("Your accounts are locked.")
        capture("finance_locked", dark)
    }

    private fun botanyNoKeys(dark: Boolean) {
        theme(dark)
        FakeServerReplies.nothingSetUp(server)
        signedInWithSession("Test User")
        compose.openApp(server = server)
        tab("Botany").performClick()
        compose.waitForText("Add a key")
        capture("botany_no_keys", dark)
    }

    private fun botanyAddingKeys(dark: Boolean) {
        theme(dark)
        FakeServerReplies.nothingSetUp(server)
        signedInWithSession("Test User")
        compose.openApp(server = server)
        tab("Botany").performClick()
        compose.waitForText("Add a key").performClick()
        compose.waitForText("Add your Pl@ntNet key")
        capture("botany_adding_keys", dark)
    }

    private fun botanyResult(dark: Boolean) {
        theme(dark)
        FakeServerReplies.plantNetOnly(server)
        signedInWithSession("Test User")
        compose.openApp(server = server, photos = listOf(samplePlantPhoto()))
        tab("Botany").performClick()
        compose.waitForText("Choose photos").performClick()
        compose.waitForText("Pl@ntNet's closest matches")
        capture("botany_result", dark)
    }

    private fun botanyPhotosTaken(dark: Boolean) {
        theme(dark)
        FakeServerReplies.plantNetOnly(server)
        signedInWithSession("Test User")
        compose.openApp(server = server, photos = listOf(samplePlantPhoto()))
        tab("Botany").performClick()
        compose.waitForText("Take a photo").performClick()
        compose.waitForText("Take another").performClick()
        compose.waitForText("2 of 5 photos taken")
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Taken photo 2").fetchSemanticsNodes().isNotEmpty() }
        capture("botany_photos_taken", dark)
    }

    private fun botanySignedOut(dark: Boolean) {
        theme(dark)
        compose.openApp(server = server)
        compose.onNodeWithText("Skip for now").performClick()
        tab("Botany").performClick()
        compose.waitForShown("Sign in with Google on the Homes tab to use this", substring = true)
        capture("botany_signed_out", dark)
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

    private fun settingsConnections(dark: Boolean) {
        FinanceLock.unlock()
        openSetUp(dark)
        compose.waitForText(FakeServerReplies.BANK_NAME, substring = true)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForText("Fake test bank")
        capture("settings_connections", dark)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun addSheet(dark: Boolean) {
        theme(dark)
        FakeServerReplies.nothingSetUp(server)
        signedInWithSession("Test User")
        compose.openApp(server = server)
        tab("Finance").performClick()
        compose.waitForText("Add a bank").performClick()
        compose.waitForText("Bank or card")
        compose.waitForIdle()
        // The sheet is a window of its own, so this takes the whole screen.
        captureScreenRoboImage("src/test/screenshots/add_sheet_${if (dark) "dark" else "light"}.png", options)
    }

    private fun plaidSetup(dark: Boolean) {
        theme(dark)
        FakeServerReplies.nothingSetUp(server)
        signedInWithSession("Test User")
        compose.openApp(server = server)
        tab("Finance").performClick()
        compose.waitForText("Add a bank").performClick()
        compose.waitForText("Bank or card").performClick()
        compose.waitForText("Step 1 of 5")
        capture("plaid_setup", dark)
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
    @Test fun financeOpenLight() = financeOpen(dark = false)
    @Test fun financeOpenDark() = financeOpen(dark = true)
    @Test fun accountHoldingsLight() = account(dark = false, "IRA ••4444", "VTI", "account_holdings")
    @Test fun accountHoldingsDark() = account(dark = true, "IRA ••4444", "VTI", "account_holdings")
    @Test fun accountActivityLight() = account(dark = false, "Checking ••0000", "Coffee", "account_activity")
    @Test fun accountActivityDark() = account(dark = true, "Checking ••0000", "Coffee", "account_activity")
    @Test fun financeEmptyLight() = financeEmpty(dark = false)
    @Test fun financeEmptyDark() = financeEmpty(dark = true)
    @Test fun financeLockedLight() = financeLocked(dark = false)
    @Test fun financeLockedDark() = financeLocked(dark = true)
    @Test fun botanyNoKeysLight() = botanyNoKeys(dark = false)
    @Test fun botanyNoKeysDark() = botanyNoKeys(dark = true)
    @Test fun botanyAddingKeysLight() = botanyAddingKeys(dark = false)
    @Test fun botanyAddingKeysDark() = botanyAddingKeys(dark = true)
    @Test fun botanyResultLight() = botanyResult(dark = false)
    @Test fun botanyResultDark() = botanyResult(dark = true)
    @Test fun botanyPhotosTakenLight() = botanyPhotosTaken(dark = false)
    @Test fun botanyPhotosTakenDark() = botanyPhotosTaken(dark = true)
    @Test fun botanySignedOutLight() = botanySignedOut(dark = false)
    @Test fun botanySignedOutDark() = botanySignedOut(dark = true)
    @Test fun settingsConnectionsLight() = settingsConnections(dark = false)
    @Test fun settingsConnectionsDark() = settingsConnections(dark = true)
    @Test fun addSheetLight() = addSheet(dark = false)
    @Test fun addSheetDark() = addSheet(dark = true)
    @Test fun plaidSetupLight() = plaidSetup(dark = false)
    @Test fun plaidSetupDark() = plaidSetup(dark = true)
    @Test fun homesTypingLight() = homesTyping(dark = false)
    @Test fun homesTypingDark() = homesTyping(dark = true)
    @Test fun homesResultLight() = homesResult(dark = false)
    @Test fun homesResultDark() = homesResult(dark = true)
    @Test fun settingsSignedInLight() = settings(dark = false, signedIn = true)
    @Test fun settingsSignedInDark() = settings(dark = true, signedIn = true)
    @Test fun settingsSignedOutLight() = settings(dark = false, signedIn = false)
    @Test fun settingsSignedOutDark() = settings(dark = true, signedIn = false)
}
