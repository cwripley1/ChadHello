package com.example.myapplication

import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** An optional Google sign-in. Nothing else in the app depends on it. */
@Composable
fun AccountSection(modifier: Modifier = Modifier) {
    val activity = LocalActivity.current ?: return
    val scope = rememberCoroutineScope()
    val store = remember { AccountStore(activity) }
    var name by remember { mutableStateOf(store.load()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun run(action: suspend () -> Unit) {
        busy = true
        problem = null
        scope.launch {
            try {
                action()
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

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val signedIn = name
        if (signedIn == null) {
            GoogleButton(enabled = !busy) {
                run {
                    val account = signInWithGoogle(activity)
                    store.save(account)
                    name = account
                }
            }
        } else {
            Text("Signed in as $signedIn", textAlign = TextAlign.Center)
            TextButton(enabled = !busy, onClick = {
                store.clear()
                name = null
                run { signOutOfGoogle(activity) }
            }) { Text("Sign out") }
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
