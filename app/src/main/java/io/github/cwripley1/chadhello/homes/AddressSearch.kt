package io.github.cwripley1.chadhello.homes

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.cwripley1.chadhello.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

/** A house the user looked up, with what [AddressCard] shows about it. */
class FoundAddress(
    val street: String,
    val area: String,
    val links: List<Pair<String, String>>,
    val schools: List<HomeSchool>
)

/** Looks up a typed address. Tests swap in a fake, so they never reach a real service. */
val LocalAddressLookup = staticCompositionLocalOf<suspend (Context, String) -> FoundAddress?> { ::lookUp }

/**
 * One search field for Homes. With nothing typed, its button finds the nearest home ([onFindNearest]), and [finding]
 * says that's under way. Once an address is typed, the button looks it up and shows the same details as a nearby home.
 */
@Composable
fun AddressSearch(finding: Boolean, onFindNearest: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val lookUp = LocalAddressLookup.current
    var typed by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<FoundAddress?>(null) }
    var expanded by remember { mutableStateOf(true) }
    var notes by rememberSaveable { mutableStateOf(false) }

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

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextField(
            value = typed,
            onValueChange = { typed = it.take(200) },
            placeholder = { Text("Paste or type an address") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            trailingIcon = {
                when {
                    searching || (finding && typed.isEmpty()) -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    typed.isNotEmpty() -> Row {
                        IconButton(onClick = {
                            typed = ""
                            found = null
                            message = null
                        }) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear") }
                        IconButton(onClick = ::search) {
                            Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = "Look up address", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    else -> IconButton(onClick = onFindNearest) {
                        Icon(painterResource(R.drawable.ic_my_location), contentDescription = "Find nearest home", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            maxLines = 3,
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth()
        )
        TextButton(onClick = { notes = !notes }) {
            Text(if (notes) "Hide where your address is sent" else "Where your address is sent", style = MaterialTheme.typography.labelMedium)
        }
        if (notes) {
            Text(
                "Typing an address works anywhere in the US. Sends the address to Android's address service, and its location to the City of " +
                    "Phoenix parcel map and, where the app has no zone map, the federal school search.",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "When you tap the location button, sends your location to the City of Phoenix parcel map and Android's address service, " +
                    "and where the app has no zone map, to the federal school search.",
                style = MaterialTheme.typography.bodySmall
            )
        }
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
