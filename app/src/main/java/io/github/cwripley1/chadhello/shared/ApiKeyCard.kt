package io.github.cwripley1.chadhello.shared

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

private fun steps(service: KeyService) = when (service) {
    KeyService.CLAUDE -> "1. Tap Get a key and sign in to the Claude Console.\n" +
        "2. Create a key just for this app and copy it. It's shown only once.\n" +
        "3. Come back, paste it here and tap Save."
    KeyService.PLANTNET -> "1. Tap Get a key and create a free Pl@ntNet account.\n" +
        "2. Copy your API key. Leave \"Expose my API key\" off.\n" +
        "3. Come back, paste it here and tap Save."
}

private fun cost(service: KeyService) = when (service) {
    KeyService.CLAUDE -> "Lists several plants in one photo. API use is billed separately from a Claude subscription, " +
        "so your account needs API credits. Set a low spending limit in the Console."
    KeyService.PLANTNET -> "Made for identifying plants, and shows a reference photo. Free for 500 photos a day."
}

/** Asks for the user's own key for one service. */
@Composable
fun ApiKeyCard(service: KeyService, onSave: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    // Plain remember, so the key isn't written to the app's saved screen state.
    var entry by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add your ${service.label} key", style = MaterialTheme.typography.titleMedium)
            Text(cost(service), style = MaterialTheme.typography.bodySmall)
            Text(steps(service))
            OutlinedTextField(
                value = entry,
                onValueChange = {
                    entry = it
                    problem = null
                },
                label = { Text("${service.label} key") },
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
                        problem = keyProblem(service, key)
                        if (problem == null) onSave(key)
                    }
                ) { Text("Save") }
                TextButton(onClick = { uriHandler.openUri(service.keysPage) }) { Text("Get a key") }
            }
            Text(
                "Your server checks the key with ${service.label}, then keeps it encrypted. It never comes back to this phone.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
