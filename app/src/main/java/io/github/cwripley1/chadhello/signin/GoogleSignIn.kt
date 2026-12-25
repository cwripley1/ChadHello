package io.github.cwripley1.chadhello.signin

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import io.github.cwripley1.chadhello.shared.PhoneCipher
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Public, not a secret. Google matches it to this build's own Android client ID by package name and signing key. */
private const val WEB_CLIENT_ID = "1009095876547-o0gcu9ngarn3r1pice04ll99nfv7gt7r.apps.googleusercontent.com"

/** Signs in with Google, and with this app's server if it can. Throws [GetCredentialException] if Google fails. */
suspend fun signInWithGoogle(activity: Activity): SignedIn = signIn(
    SignInServer(),
    // The kind of error only, in case its message holds something private.
    onServerProblem = { Log.w("SignInServer", "Signed in without the server: ${it.javaClass.simpleName}") }
) { nonce -> pickGoogleAccount(activity, nonce) }

/** Shows Google's account picker. The app doesn't verify the ID token, so the name must not unlock anything. */
private suspend fun pickGoogleAccount(activity: Activity, nonce: String?): GoogleAccount {
    val option = GetSignInWithGoogleOption.Builder(WEB_CLIENT_ID).apply { nonce?.let { setNonce(it) } }.build()
    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
    val credential = CredentialManager.create(activity).getCredential(activity, request).credential
    check(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        "Unexpected kind of sign-in"
    }
    val account = GoogleIdTokenCredential.createFrom(credential.data)
    return GoogleAccount(greetingName(account.givenName, account.displayName), account.idToken)
}

/** Ends the session on the server. If that fails, it ends by itself, and this phone has already forgotten it. */
suspend fun signOutOfServer(token: String, address: String = SERVER_URL) {
    try {
        SignInServer(address).signOut(token)
    } catch (e: IOException) {
        Log.w("SignInServer", "Couldn't end the session: ${e.javaClass.simpleName}")
    }
}

/** Tells the phone's sign-in services to forget the choice, so the next sign-in asks again. */
suspend fun signOutOfGoogle(context: Context) {
    try {
        CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
    } catch (_: ClearCredentialException) {
        // The app has already forgotten the account, which is what signing out promises.
    }
}

/** The first name if there is one. An account with no name at all gets "Hello there!". */
fun greetingName(givenName: String?, displayName: String?): String =
    listOfNotNull(givenName, displayName).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "there"

/** What to tell the user, or null if they simply closed the picker. */
fun signInProblem(e: Exception): String? = when (e) {
    // Google also reports a build it doesn't recognize as a cancellation.
    is GetCredentialCancellationException ->
        if (e.message.orEmpty().contains("reauth", ignoreCase = true)) "Google couldn't confirm this account for this app. Try again later." else null
    is NoCredentialException -> "No Google account is available. Add one in Android's settings, then try again."
    is GetCredentialProviderConfigurationException, is GetCredentialUnsupportedException ->
        "Signing in needs Google Play services. Update it, then try again."
    else -> "Couldn't sign in. Check your connection and try again."
}

/** True once a session has run out. False if there never was one, as for anyone the server doesn't accept. */
fun hasExpired(expiresAt: Long?, nowSeconds: Long): Boolean = expiresAt != null && expiresAt <= nowSeconds

/**
 * Remembers the signed-in name and server session on this phone, or that the user skipped signing in.
 * The session token is encrypted, and the file is left out of backups in res/xml.
 */
class AccountStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("google_account", Context.MODE_PRIVATE)
    private val cipher = PhoneCipher("server_session")

    val name: String? get() = preferences.getString("name", null)

    val sessionExpired: Boolean
        get() = hasExpired(
            if (preferences.contains("session_expires")) preferences.getLong("session_expires", 0) else null,
            System.currentTimeMillis() / 1000
        )

    /** Whether the server should accept this phone. It can still refuse, for example if the account was deleted there. */
    val hasSession: Boolean get() = preferences.contains("session") && !sessionExpired

    /** The server session's token, or null if there isn't one. Never show or log it. */
    suspend fun sessionToken(): String? = withContext(Dispatchers.IO) {
        if (!hasSession) null else preferences.getString("session", null)?.let { runCatching { cipher.decrypt(it) }.getOrNull() }
    }

    /** Replaces any earlier sign-in. */
    suspend fun save(account: SignedIn) = withContext(Dispatchers.IO) {
        val session = account.session
        // If this phone can't encrypt it, go without a session rather than save it in the open.
        val encrypted = session?.let { runCatching { cipher.encrypt(it.token) }.getOrNull() }
        preferences.edit().clear().putString("name", account.name).putBoolean("server_full", account.serverFull).apply {
            if (session != null && encrypted != null) putString("session", encrypted).putLong("session_expires", session.expiresAt)
        }.apply()
    }

    /** The server refused this account at the last sign-in because it was full. */
    val serverFull: Boolean get() = preferences.getBoolean("server_full", false)

    val skipped: Boolean get() = preferences.getBoolean("skipped", false)

    fun skip() = preferences.edit().putBoolean("skipped", true).apply()

    /** Forgets everything, so the app starts with the sign-in screen again. Returns a way to read the old session token, if any. */
    fun clear(): suspend () -> String? {
        val encrypted = preferences.getString("session", null)
        preferences.edit().clear().apply()
        return { encrypted?.let { withContext(Dispatchers.IO) { runCatching { cipher.decrypt(it) }.getOrNull() } } }
    }
}
