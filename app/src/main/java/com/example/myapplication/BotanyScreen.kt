package com.example.myapplication

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_PHOTOS = 10

private data class BotanyResults(val plants: List<Plant<ImageBitmap>>, val withoutPlants: Int, val unreadable: Int)

@Composable
fun BotanyScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyStore = remember { ApiKeyStore(context) }
    var apiKey by remember { mutableStateOf<String?>(null) }
    var keyLoaded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<BotanyResults?>(null) }

    LaunchedEffect(Unit) {
        apiKey = withContext(Dispatchers.IO) { keyStore.load() }
        keyLoaded = true
    }

    fun saveKey(key: String) {
        message = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { keyStore.save(key) }
                apiKey = key
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "This phone couldn't store the key securely."
            }
        }
    }

    fun removeKey() {
        message = null
        scope.launch {
            withContext(Dispatchers.IO) { keyStore.clear() }
            apiKey = null
        }
    }

    fun identify(photos: List<Uri>) {
        val identifier = ClaudePlantIdentifier(apiKey ?: return)
        results = null
        message = null
        progress = "Starting…"
        scope.launch {
            val matches = mutableListOf<Pair<ImageBitmap, List<PlantMatch>>>()
            var unreadable = 0
            try {
                photos.forEachIndexed { index, uri ->
                    progress = "Photo ${index + 1} of ${photos.size}…"
                    try {
                        val photo = loadPhoto(context, uri)
                        matches += photo.thumbnail to identifier.identify(photo.jpeg)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ClaudeException) {
                        throw e
                    } catch (_: Exception) {
                        unreadable++
                    }
                }
            } catch (e: ClaudeException) {
                // The rest would fail the same way, so stop and keep what was found.
                message = e.message
            } finally {
                results = BotanyResults(groupPlants(matches), matches.count { it.second.isEmpty() }, unreadable)
                progress = null
            }
        }
    }

    // The system picker shares only the chosen photos, so the app needs no photo permission.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { photos ->
        // Some older pickers ignore the limit.
        if (photos.isNotEmpty()) identify(photos.take(MAX_PHOTOS))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Botany", style = MaterialTheme.typography.displayMedium)
        if (keyLoaded && apiKey == null) {
            Text("Choose photos, and Claude lists the plants in them.")
            ApiKeyCard(onSave = ::saveKey)
        }
        if (apiKey != null) {
            Button(
                enabled = progress == null,
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            ) { Text(progress ?: "Choose photos") }
            Text(
                "Sends the photos you choose to Anthropic's Claude, without their location, and bills your API account.",
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(enabled = progress == null, onClick = ::removeKey) { Text("Remove API key") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        results?.let { PlantList(it) }
    }
}

@Composable
private fun PlantList(results: BotanyResults) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (results.plants.isNotEmpty()) {
            Text("Plants: ${results.plants.size}", style = MaterialTheme.typography.titleMedium)
            Text(
                "Claude can be wrong. Don't eat or handle a plant based on this.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        results.plants.forEach { PlantCard(it) }
        if (results.withoutPlants > 0) Text("No plants found in ${photoCount(results.withoutPlants)}.")
        if (results.unreadable > 0) {
            Text("Couldn't check ${photoCount(results.unreadable)}.", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun PlantCard(plant: Plant<ImageBitmap>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(plant.commonName, style = MaterialTheme.typography.titleMedium)
            Text(plant.scientificName, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
            Text(
                "Seen in ${photoCount(plant.photos.size)}. ${plant.bestConfidence.label} confidence",
                style = MaterialTheme.typography.bodySmall
            )
            Row(
                Modifier
                    .padding(top = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                plant.photos.forEach { photo ->
                    Image(
                        bitmap = photo,
                        contentDescription = "Photo of ${plant.commonName}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                }
            }
        }
    }
}

private fun photoCount(count: Int) = if (count == 1) "1 photo" else "$count photos"
