package com.example.myapplication

import android.app.Activity
import android.content.Context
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

/** Public, not a secret. Google matches it to this build's own Android client ID by package name and signing key. */
private const val WEB_CLIENT_ID = "1009095876547-o0gcu9ngarn3r1pice04ll99nfv7gt7r.apps.googleusercontent.com"

/**
 * Shows Google's account picker and returns the name to greet them by. Throws [GetCredentialException] if that fails.
 * Nothing verifies the ID token yet, so the name must not unlock anything.
 */
suspend fun signInWithGoogle(activity: Activity): String {
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(GetSignInWithGoogleOption.Builder(WEB_CLIENT_ID).build())
        .build()
    val credential = CredentialManager.create(activity).getCredential(activity, request).credential
    check(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        "Unexpected kind of sign-in"
    }
    val account = GoogleIdTokenCredential.createFrom(credential.data)
    return greetingName(account.givenName, account.displayName)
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

/** Remembers the signed-in name on this phone, or that the user skipped signing in. The file is left out of backups in res/xml. */
class AccountStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("google_account", Context.MODE_PRIVATE)

    fun load(): String? = preferences.getString("name", null)

    fun save(name: String) = preferences.edit().putString("name", name).apply()

    val skipped: Boolean get() = preferences.getBoolean("skipped", false)

    fun skip() = preferences.edit().putBoolean("skipped", true).apply()

    /** Forgets both, so the app starts with the sign-in screen again. */
    fun clear() = preferences.edit().clear().apply()
}
