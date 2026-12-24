package io.github.cwripley1.chadhello.homes

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

private class FoundAddress(
    val street: String,
    val area: String,
    val links: List<Pair<String, String>>,
    val schools: List<HomeSchool>
)

/** Shows the same details as a nearby home, for an address the user types or pastes. */
@Composable
fun AddressSearch(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<FoundAddress?>(null) }
    var expanded by remember { mutableStateOf(true) }

    fun search() {
        if (typed.isBlank() || searching) return
        focus.clearFocus()
        searching = true
        message = null
        found = null
        scope.launch {
            try {
                found = lookUp(context, typed)
                expanded = true
                if (found == null) message = "Couldn't find that house. Include the house number, street, city and ZIP."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong."
            } finally {
                searching = false
            }
        }
    }

    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it.take(200) },
            label = { Text("Paste an address") },
            trailingIcon = {
                if (typed.isNotEmpty() && !searching) TextButton(onClick = {
                    typed = ""
                    found = null
                    message = null
                }) { Text("Clear") }
            },
            maxLines = 3,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth()
        )
        Button(enabled = typed.isNotBlank() && !searching, onClick = ::search) {
            Text(if (searching) "Looking up…" else "Look up address")
        }
        Text(
            "Works anywhere in the US. Sends the address to Android's address service, and its location to the City of " +
                "Phoenix parcel map and, where the app has no zone map, the federal school search.",
            style = MaterialTheme.typography.bodySmall
        )
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        found?.let {
            AddressCard(it.street, it.area, null, it.schools, it.links, expanded) { expanded = !expanded }
        }
    }
}

/** Null if the house can't be found. */
private suspend fun lookUp(context: Context, typed: String): FoundAddress? {
    val address = findAddress(context, typed) ?: return null
    val finder = loadSchoolFinder(context)
    // The city's map has the exact lot, which is safer near a zone line. It has only single-family homes in its area.
    val home = try {
        nearestHomes(address.point, count = 40).firstOrNull { isSameHouse(address.street, it.street) }
    } catch (_: IOException) {
        null
    }
    return if (home != null) FoundAddress(
        home.street, "${home.city}, AZ ${home.zip}",
        listOf("Zillow" to home.zillowUrl, "County record" to home.countyUrl),
        finder.schoolsAnywhere(home.center)
    ) else FoundAddress(
        address.street, address.area,
        listOfNotNull(address.zillowUrl?.let { "Zillow" to it }),
        finder.schoolsAnywhere(address.point)
    )
}
