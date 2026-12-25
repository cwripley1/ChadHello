package io.github.cwripley1.chadhello.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Checks GitHub once when the app opens. Null until a newer release is found, and when there isn't one. */
@Composable
fun rememberAppUpdate(): AppUpdate? {
    val context = LocalContext.current
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    LaunchedEffect(Unit) {
        try {
            update = findUpdate(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline or GitHub is busy. The next launch checks again.
        }
    }
    return update
}

/** Offers [update], a newer release. Shows nothing when it's null. */
@Composable
fun UpdateCard(update: AppUpdate?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun install(available: AppUpdate) {
        message = null
        val packages = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packages.canRequestPackageInstalls()) {
            message = "Allow ChadHello to install apps, then come back and tap Update again."
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
            } catch (_: Exception) {
                message = "Allow ChadHello to install unknown apps in Android's settings, then tap Update again."
            }
            return
        }
        installing = true
        scope.launch {
            try {
                installUpdate(context, available)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Couldn't update."
            } finally {
                installing = false
            }
        }
    }

    update?.let { available ->
        Card(modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Version ${available.version} is available", style = MaterialTheme.typography.titleMedium)
                Text("The app closes when the update finishes. Open it again to use the new version.")
                Button(enabled = !installing, onClick = { install(available) }) {
                    Text(if (installing) "Updating…" else "Update")
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
