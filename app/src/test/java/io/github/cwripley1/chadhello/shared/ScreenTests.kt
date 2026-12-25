package io.github.cwripley1.chadhello.shared

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.cwripley1.chadhello.signin.AccountStore
import io.github.cwripley1.chadhello.homes.FoundAddress
import io.github.cwripley1.chadhello.homes.LocalAddressLookup
import io.github.cwripley1.chadhello.signin.AppStart
import io.github.cwripley1.chadhello.signin.GoogleAccounts
import io.github.cwripley1.chadhello.signin.LocalGoogleAccounts
import io.github.cwripley1.chadhello.signin.LocalServerAddress
import io.github.cwripley1.chadhello.signin.ServerSession
import io.github.cwripley1.chadhello.signin.SignedIn
import io.github.cwripley1.chadhello.ui.theme.ChadHelloTheme
import kotlinx.coroutines.runBlocking

/** Stands in for Google in screen tests. Signing in always works as [name], with no server session. */
class FakeGoogleAccount(val name: String = "Test User") : GoogleAccounts {
    var signIns = 0
        private set
    var signOuts = 0
        private set

    override suspend fun signIn(activity: Activity): SignedIn {
        signIns++
        return SignedIn(name, session = null)
    }

    override suspend fun signOut(context: Context) {
        signOuts++
    }
}

/** A typed address lookup for tests: finds nothing, and never reaches a real service. */
val NoAddresses: suspend (Context, String) -> FoundAddress? = { _, _ -> null }

/**
 * Opens the whole app as it starts on a phone, with [google] in place of Google, [addresses] in place of the real
 * address lookup, [server] in place of ChadHello's server (none at all if it's left out), a [FakeAndroidKeyStore]
 * and the app's fixed colors. With [photos], it also fakes the photo picker and the camera, and returns the fake.
 */
fun ComposeContentTestRule.openApp(
    google: GoogleAccounts = FakeGoogleAccount(),
    addresses: suspend (Context, String) -> FoundAddress? = NoAddresses,
    server: FakeChadHelloServer? = null,
    photos: List<Uri>? = null
): PickedPhotos? {
    FakeAndroidKeyStore.install()
    forgetFileProviderFolders()
    val picked = photos?.let(::PickedPhotos)
    setContent {
        if (picked == null) App(google, addresses, server?.address ?: NO_SERVER)
        else CompositionLocalProvider(LocalActivityResultRegistryOwner provides picked) {
            App(google, addresses, server?.address ?: NO_SERVER)
        }
    }
    return picked
}

/**
 * Answers the screens the app opens for a result: the camera saves [samplePlantPhoto] where the app asked, Android
 * says no to every permission, and every other screen answers with [photos], as if they were picked in Android's
 * photo picker. Only for tests that take or pick photos, since it answers any other screen the same way.
 */
class PickedPhotos(photos: List<Uri>) : ActivityResultRegistryOwner {
    /** How many times the camera was opened. */
    var cameraOpened = 0
        private set

    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            when (contract) {
                is ActivityResultContracts.TakePicture -> {
                    cameraOpened++
                    val context = ApplicationProvider.getApplicationContext<Context>()
                    context.contentResolver.openOutputStream(input as Uri)!!.use { out ->
                        context.contentResolver.openInputStream(samplePlantPhoto())!!.use { it.copyTo(out) }
                    }
                    dispatchResult(requestCode, true)
                }
                is ActivityResultContracts.RequestPermission -> dispatchResult(requestCode, false)
                else -> dispatchResult(requestCode, photos)
            }
        }
    }
}

/**
 * FileProvider remembers the app's folders for as long as the computer runs tests, but Robolectric gives each test new
 * ones, so a second test would get "Failed to find configured root" when the camera saves a photo. On a phone the
 * folders never move.
 */
private fun forgetFileProviderFolders() {
    val folders = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
    synchronized(folders) { folders.clear() }
}

/** A made-up plant photo, a green square, saved where the app can open it. */
fun samplePlantPhoto(): Uri {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val file = File(context.cacheDir, "sample-plant.jpg")
    val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(60, 140, 70)) }
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    return Uri.fromFile(file)
}

/** Refuses every connection, so a test without a [FakeChadHelloServer] can never reach the real server. */
private const val NO_SERVER = "http://127.0.0.1:9"

@Composable
private fun App(google: GoogleAccounts, addresses: suspend (Context, String) -> FoundAddress?, server: String) {
    ChadHelloTheme {
        CompositionLocalProvider(LocalGoogleAccounts provides google, LocalAddressLookup provides addresses, LocalServerAddress provides server) { AppStart() }
    }
}

/**
 * Saves a sign-in from an earlier launch, so [openApp] starts signed in as [name], with a made-up server session
 * that only a [FakeChadHelloServer] accepts. Botany and Finance then use the fake server.
 */
fun signedInWithSession(name: String = "Test User") = runBlocking {
    FakeAndroidKeyStore.install()
    val inADay = System.currentTimeMillis() / 1000 + 86_400
    AccountStore(ApplicationProvider.getApplicationContext()).save(SignedIn(name, ServerSession("fake-session", inADay)))
}

/**
 * Saves a sign-in from an earlier launch with no server session, so [openApp] starts signed in as [name].
 * [sessionExpiresAt] is in seconds.
 */
fun signedInBefore(name: String = "Test User", sessionExpiresAt: Long? = null) {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.getSharedPreferences("google_account", Context.MODE_PRIVATE).edit()
        .putString("name", name)
        .apply { sessionExpiresAt?.let { putLong("session_expires", it) } }
        .commit()
}

/**
 * Waits until [text] is on screen, then returns it. Use it after anything that loads or saves in the background,
 * such as signing in or opening Finance, because the test doesn't wait for that work by itself.
 */
fun ComposeContentTestRule.waitForText(text: String, substring: Boolean = false): SemanticsNodeInteraction {
    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }
    return onNodeWithText(text, substring)
}

/**
 * Waits until [text] is on screen where the user can see it. Use it for text that more than one tab shows,
 * since every tab stays loaded beside the one in view.
 */
fun ComposeContentTestRule.waitForShown(text: String, substring: Boolean = false) {
    waitUntil(timeoutMillis = 5_000) {
        val nodes = onAllNodesWithText(text, substring)
        nodes.fetchSemanticsNodes().indices.any { runCatching { nodes[it].assertIsDisplayed() }.isSuccess }
    }
}
