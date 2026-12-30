package io.github.cwripley1.chadhello.signin

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.cwripley1.chadhello.AppScreen
import io.github.cwripley1.chadhello.R
import io.github.cwripley1.chadhello.shared.deleteOldFinanceData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Signs in and out with Google. Screen tests provide a fake account instead, so they never reach Google. */
interface GoogleAccounts {
    suspend fun signIn(activity: Activity): SignedIn
    suspend fun signOut(context: Context)
}

private object RealGoogleAccounts : GoogleAccounts {
    override suspend fun signIn(activity: Activity) = signInWithGoogle(activity)
    override suspend fun signOut(context: Context) = signOutOfGoogle(context)
}

val LocalGoogleAccounts = staticCompositionLocalOf<GoogleAccounts> { RealGoogleAccounts }

/** Opens on the sign-in screen until the user signs in or skips it, then shows the app. Signing out comes back here. */
@Composable
fun AppStart() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val google = LocalGoogleAccounts.current
    val server = LocalServerAddress.current
    val store = remember { AccountStore(context) }
    var name by remember { mutableStateOf(store.name) }
    var expired by remember { mutableStateOf(store.sessionExpired) }
    var hasSession by remember { mutableStateOf(store.hasSession) }
    var full by remember { mutableStateOf(store.serverFull) }
    var skipped by remember { mutableStateOf(store.skipped) }

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { deleteOldFinanceData(context) } }

    suspend fun signedIn(account: SignedIn) {
        store.save(account)
        name = account.name
        expired = false
        hasSession = store.hasSession
        full = account.serverFull
    }

    if (name == null && !skipped) {
        SignInScreen(onSignedIn = ::signedIn, onSkip = {
            store.skip()
            skipped = true
        })
    } else {
        AppScreen(name, expired, serverNeed(name, expired, hasSession, full), onSignedIn = ::signedIn, onSignOut = {
            val oldToken = store.clear()
            name = null
            expired = false
            hasSession = false
            full = false
            skipped = false
            scope.launch { google.signOut(context) }
            scope.launch { oldToken()?.let { signOutOfServer(it, server) } }
        })
    }
}

@Composable
private fun SignInScreen(onSignedIn: suspend (SignedIn) -> Unit, onSkip: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Welcome to ChadHello", style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
            SignInButton(onSignedIn)
            TextButton(onClick = onSkip) { Text("Skip for now") }
            Text(
                "Signing in is optional, but Botany needs it, because it keeps your keys on ChadHello's server. " +
                    "The server never saves your name or email.",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** Signs in with Google and shows what went wrong, if anything. */
@Composable
fun SignInButton(onSignedIn: suspend (SignedIn) -> Unit, modifier: Modifier = Modifier) {
    val activity = LocalActivity.current ?: return
    val google = LocalGoogleAccounts.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        GoogleButton(enabled = !busy) {
            busy = true
            problem = null
            scope.launch {
                try {
                    onSignedIn(google.signIn(activity))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The kind of error only, because its message could name the account.
                    Log.w("GoogleSignIn", "Sign-in failed: ${e.javaClass.simpleName}")
                    problem = signInProblem(e)
                } finally {
                    busy = false
                }
            }
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
    }
}

/** Colors, logo and spacing follow Google's branding rules, so they don't use the app's theme. */
@Composable
private fun GoogleButton(enabled: Boolean, onClick: () -> Unit) {
    val dark = isSystemInDarkTheme()
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (dark) Color(0xFF131314) else Color.White,
            contentColor = if (dark) Color(0xFFE3E3E3) else Color(0xFF1F1F1F)
        ),
        border = BorderStroke(1.dp, if (dark) Color(0xFF8E918F) else Color(0xFF747775)),
        contentPadding = PaddingValues(horizontal = 12.dp)
    ) {
        Image(painterResource(R.drawable.ic_google), contentDescription = null, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text("Sign in with Google")
    }
}
