package com.example.myapplication

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class Results(
    val accuracyMeters: Float,
    val homes: Result<List<Home>>,
    val androidAddress: Result<String?>
)

@Composable
fun NearestHomeScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<Results?>(null) }

    @SuppressLint("MissingPermission") // Only called once precise location is granted.
    fun search() {
        searching = true
        message = null
        results = null
        scope.launch {
            try {
                results = findAddresses(context)
                if (results == null) message = "Couldn't get your location. Try again outside."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong."
            } finally {
                searching = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) search()
        else message = "Finding the nearest home needs precise location. You can allow it in the app's settings."
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Greeting(name = "Chad")
        Button(
            enabled = !searching,
            onClick = {
                val fine = Manifest.permission.ACCESS_FINE_LOCATION
                if (ContextCompat.checkSelfPermission(context, fine) == PackageManager.PERMISSION_GRANTED) search()
                else permissionLauncher.launch(arrayOf(fine, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        ) { Text(if (searching) "Finding…" else "Find nearest home") }
        Text(
            "Sends your location to the City of Phoenix parcel map and Android's address service when you tap.",
            style = MaterialTheme.typography.bodySmall
        )
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        results?.let { ResultsList(it) }
    }
}

@Composable
private fun ResultsList(results: Results) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Location accurate to about ${feet(results.accuracyMeters.toDouble())}")

        Text("Phoenix parcel map", style = MaterialTheme.typography.titleLarge)
        results.homes.fold(
            onSuccess = { homes ->
                if (homes.isEmpty()) Text("No single-family homes found nearby. This map may not cover areas outside Phoenix.")
                homes.forEach { HomeCard(it) }
            },
            onFailure = { Text("Couldn't reach the parcel map: ${it.message}") }
        )

        Text("Android address", style = MaterialTheme.typography.titleLarge)
        Text(
            results.androidAddress.fold(
                onSuccess = { it ?: "No address found." },
                onFailure = { "Couldn't look up the address: ${it.message}" }
            )
        )
    }
}

@Composable
private fun HomeCard(home: Home) {
    val uriHandler = LocalUriHandler.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(home.street, style = MaterialTheme.typography.titleMedium)
            Text("${home.city}, AZ ${home.zip}")
            Text(if (home.distanceMeters == 0.0) "You're on this lot" else "${feet(home.distanceMeters)} away")
            Row {
                TextButton(onClick = { uriHandler.openUri(home.zillowUrl) }) { Text("Zillow") }
                TextButton(onClick = { uriHandler.openUri(home.countyUrl) }) { Text("County record") }
            }
        }
    }
}

private fun feet(meters: Double) = "${(meters * 3.28084).roundToInt()} ft"

/** Runs both lookups at once; one failing doesn't hide the other. Null means no location fix. */
@RequiresPermission(Manifest.permission.ACCESS_FINE_LOCATION)
private suspend fun findAddresses(context: Context): Results? {
    val location = currentLocation(context) ?: return null
    val point = GeoPoint(location.latitude, location.longitude)
    return coroutineScope {
        val homes = async { attempt { nearestHomes(point) } }
        val address = async { attempt { geocoderAddress(context, point) } }
        Results(location.accuracy, homes.await(), address.await())
    }
}

private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
