package com.example.myapplication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private const val KEYS_PAGE = "https://platform.claude.com/settings/keys"

/** Asks for the user's own Claude API key. */
@Composable
fun ApiKeyCard(onSave: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    // Plain remember, so the key isn't written to the app's saved screen state.
    var entry by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add your Claude API key", style = MaterialTheme.typography.titleMedium)
            Text(
                "1. Tap Get a key and sign in to the Claude Console.\n" +
                    "2. Create a key just for this app and copy it. It's shown only once.\n" +
                    "3. Come back, paste it here and tap Save."
            )
            Text(
                "API use is billed separately from a Claude subscription, so your account needs API credits. " +
                    "Set a low spending limit in the Console.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = entry,
                onValueChange = {
                    entry = it
                    problem = null
                },
                label = { Text("API key") },
                singleLine = true,
                isError = problem != null,
                supportingText = problem?.let { { Text(it) } },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = entry.isNotBlank(),
                    onClick = {
                        val key = entry.trim()
                        problem = apiKeyProblem(key)
                        if (problem == null) onSave(key)
                    }
                ) { Text("Save") }
                TextButton(onClick = { uriHandler.openUri(KEYS_PAGE) }) { Text("Get a key") }
            }
            Text(
                "Your key is encrypted on this phone and sent only to Anthropic, the company that makes Claude.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
