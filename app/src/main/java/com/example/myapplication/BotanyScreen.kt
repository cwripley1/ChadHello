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
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val MAX_PHOTOS = 10

private data class BotanyResults(val plants: List<Plant<ImageBitmap>>, val withoutPlants: Int, val unreadable: Int)

@Composable
fun BotanyScreen(modifier: Modifier = Modifier, identifier: PlantIdentifier = samplePlantIdentifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<BotanyResults?>(null) }

    fun identify(photos: List<Uri>) {
        results = null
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
                    } catch (_: Exception) {
                        unreadable++
                    }
                }
                results = BotanyResults(groupPlants(matches), matches.count { it.second.isEmpty() }, unreadable)
            } finally {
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
        Button(
            enabled = progress == null,
            onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        ) { Text(progress ?: "Choose photos") }
        Text(
            "Preview: the plants listed are samples, not what's in your photos. Your photos stay on this phone.",
            style = MaterialTheme.typography.bodySmall
        )
        results?.let { PlantList(it) }
    }
}

@Composable
private fun PlantList(results: BotanyResults) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (results.plants.isNotEmpty()) {
            Text("Sample plants: ${results.plants.size}", style = MaterialTheme.typography.titleMedium)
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
                "Seen in ${photoCount(plant.photos.size)}, ${(plant.bestConfidence * 100).roundToInt()}% match",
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
