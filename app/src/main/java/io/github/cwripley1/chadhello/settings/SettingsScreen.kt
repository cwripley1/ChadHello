package io.github.cwripley1.chadhello.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.cwripley1.chadhello.R
import io.github.cwripley1.chadhello.signin.SignInButton
import io.github.cwripley1.chadhello.signin.SignedIn
import io.github.cwripley1.chadhello.update.AppUpdate
import io.github.cwripley1.chadhello.update.ShareAppButton
import io.github.cwripley1.chadhello.update.UpdateCard

/**
 * Everything that isn't a tab's main job: the account, every connection, Finance's options and the app itself.
 * The tabs fill in their connections and options through [LocalAppHub].
 * [update] is a newer release, or null when there isn't one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    name: String?,
    expired: Boolean,
    update: AppUpdate?,
    onSignedIn: suspend (SignedIn) -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
                }
            )
        }
    ) { innerPadding ->
        Column(
            Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Heading("Account")
            Group {
                if (name != null) {
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = { Text(if (expired) "Your sign-in has expired" else "Signed in with Google") },
                        trailingContent = { TextButton(onClick = onSignOut) { Text("Sign out") } },
                        colors = rowColors()
                    )
                }
                if (name == null || expired) {
                    ListItem(
                        headlineContent = { Text(if (name == null) "Not signed in" else "Sign in again") },
                        supportingContent = { Text("Botany and Finance need it, because they keep your keys on ChadHello's server.") },
                        colors = rowColors()
                    )
                    SignInButton(onSignedIn, Modifier.fillMaxWidth().padding(bottom = 12.dp))
                }
            }
            val hub = LocalAppHub.current
            Heading("Connections")
            Group {
                hub.parts[SettingsPart.BANK_CONNECTIONS]?.invoke()
                hub.parts[SettingsPart.PLANT_CONNECTIONS]?.invoke()
                ListItem(
                    headlineContent = { Text("Add a connection") },
                    leadingContent = { Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    colors = rowColors(),
                    modifier = Modifier.clickable { hub.adding = true }
                )
            }
            hub.parts[SettingsPart.FINANCE]?.let { finance ->
                Heading("Finance")
                Group { finance() }
            }
            Heading("App")
            UpdateCard(update)
            Group {
                ListItem(
                    headlineContent = { Text("Download link") },
                    supportingContent = { Text("Always gets the newest version") },
                    trailingContent = { ShareAppButton() },
                    colors = rowColors()
                )
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 12.dp))

@Composable
private fun Group(content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column { content() }
    }
}

/** Rows in a Settings group sit on the group's own color. */
@Composable
fun rowColors() = ListItemDefaults.colors(containerColor = Color.Transparent)
