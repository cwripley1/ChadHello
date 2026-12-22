package com.example.myapplication

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val MAX_PHOTOS = 10
private const val PLANTNET_SITE = "https://my.plantnet.org/"

private sealed interface Answer<out T> {
    /** No key for this service, or it stopped working partway through. */
    data object NotAsked : Answer<Nothing>
    data object Failed : Answer<Nothing>
    data class Got<T>(val value: T) : Answer<T>
}

private class PlantNetResult(val match: PlantNetMatch?, val reference: ImageBitmap?)

private class PhotoResult(
    val photo: ImageBitmap,
    val plantNet: Answer<PlantNetResult>,
    val claude: Answer<List<PlantMatch>>
)

@Composable
fun BotanyScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyStore = remember { ApiKeyStore(context) }
    var keys by remember { mutableStateOf<Map<KeyService, String>?>(null) }
    var place by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var problems by remember { mutableStateOf(emptyList<String>()) }
    var results by remember { mutableStateOf(emptyList<PhotoResult>()) }
    var unreadable by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        keys = withContext(Dispatchers.IO) {
            // 1.0.16 saved a typed-in city, which is no longer used.
            context.getSharedPreferences("botany", Context.MODE_PRIVATE).edit().clear().apply()
            KeyService.entries.mapNotNull { service -> keyStore.load(service)?.let { service to it } }.toMap()
        }
    }

    fun saveKey(service: KeyService, key: String) {
        problems = emptyList()
        scope.launch {
            try {
                withContext(Dispatchers.IO) { keyStore.save(service, key) }
                keys = keys.orEmpty() + (service to key)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problems = listOf("This phone couldn't store the key securely.")
            }
        }
    }

    fun removeKey(service: KeyService) {
        problems = emptyList()
        scope.launch {
            withContext(Dispatchers.IO) { keyStore.clear(service) }
            keys = keys.orEmpty() - service
        }
    }

    fun identify(photos: List<Uri>) {
        var plantNet = keys?.get(KeyService.PLANTNET)?.let { PlantNet(it) }
        val claudeKey = keys?.get(KeyService.CLAUDE)
        results = emptyList()
        problems = emptyList()
        unreadable = 0
        place = null
        progress = "Starting…"
        scope.launch {
            try {
                if (claudeKey != null) place = cityOrNull(context)
                var claude = claudeKey?.let { ClaudePlants(it, place.orEmpty()) }
                photos.forEachIndexed { index, uri ->
                    if (plantNet == null && claude == null) return@forEachIndexed
                    progress = "Photo ${index + 1} of ${photos.size}…"
                    val photo = try {
                        loadPhoto(context, uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        unreadable++
                        return@forEachIndexed
                    }
                    results = results + coroutineScope {
                        val fromPlantNet = async {
                            ask(plantNet, onStop = { plantNet = null; problems = problems + it }) { service ->
                                val match = service.identify(photo.jpeg)
                                PlantNetResult(match, match?.reference?.let { loadReference(it) })
                            }
                        }
                        val fromClaude = async {
                            ask(claude, onStop = { claude = null; problems = problems + it }) { it.identify(photo.jpeg) }
                        }
                        PhotoResult(photo.thumbnail, fromPlantNet.await(), fromClaude.await())
                    }
                }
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

    fun openPicker() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    // Works without it too, so the picker opens whatever the answer is.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { openPicker() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Botany", style = MaterialTheme.typography.displayMedium)
        keys?.let { saved ->
            if (saved.isEmpty()) Text("Choose photos and find out which plants are in them. Add one key, or both to compare.")
            else {
                Button(
                    enabled = progress == null,
                    onClick = {
                        if (KeyService.CLAUDE in saved && !canLocate(context)) {
                            permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        } else openPicker()
                    }
                ) { Text(progress ?: "Choose photos") }
                Text(
                    "Sends the photos you choose, without their location, to " +
                        KeyService.entries.filter { it in saved }.joinToString(" and ") { it.label } +
                        ". " + (if (KeyService.CLAUDE in saved) "Claude also gets your current city and state as a hint. " else "") +
                        "For best results, use one close-up plant per photo.",
                    style = MaterialTheme.typography.bodySmall
                )
                place?.let { Text("Location hint: $it", style = MaterialTheme.typography.bodySmall) }
            }
            problems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            if (unreadable > 0) Text("Photos that couldn't be opened: $unreadable", color = MaterialTheme.colorScheme.error)
            if (results.isNotEmpty()) {
                Text(
                    "Either one can be wrong. Don't eat or handle a plant based on this.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            results.forEach { PhotoCard(it) }
            KeyService.entries.filter { it !in saved }.forEach { service ->
                ApiKeyCard(service) { saveKey(service, it) }
            }
            KeyService.entries.filter { it in saved }.forEach { service ->
                TextButton(enabled = progress == null, onClick = { removeKey(service) }) {
                    Text("Remove ${service.label} key")
                }
            }
            if (KeyService.PLANTNET in saved) PlantNetCredit()
        }
    }
}

private fun canLocate(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** The city is only a hint, so any problem finding it just leaves it out. */
@SuppressLint("MissingPermission") // Checked first.
private suspend fun cityOrNull(context: Context): String? = try {
    if (canLocate(context)) currentCity(context) else null
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** Asks one service about one photo. [onStop] gets the message when the service won't work for any photo. */
private suspend fun <S : Any, T> ask(service: S?, onStop: (String) -> Unit, question: suspend (S) -> T): Answer<T> {
    if (service == null) return Answer.NotAsked
    return try {
        Answer.Got(question(service))
    } catch (e: CancellationException) {
        throw e
    } catch (e: ServiceException) {
        onStop(e.message.orEmpty())
        Answer.Failed
    } catch (_: Exception) {
        Answer.Failed
    }
}

@Composable
private fun PhotoCard(result: PhotoResult) {
    val plantNet = (result.plantNet as? Answer.Got)?.value
    val claude = (result.claude as? Answer.Got)?.value
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CaptionedPhoto(result.photo, "Your photo", Modifier.weight(1f))
                val reference = plantNet?.match?.reference
                if (plantNet?.reference != null && reference != null) {
                    CaptionedPhoto(plantNet.reference, "Reference: ${reference.credit}", Modifier.weight(1f))
                }
            }
            if (result.plantNet != Answer.NotAsked) {
                Text("Pl@ntNet", style = MaterialTheme.typography.labelLarge)
                val match = plantNet?.match
                Text(
                    when {
                        plantNet == null -> "No answer for this photo."
                        match == null -> "No plant found."
                        else -> plantName(match.commonName, match.scientificName) + ", score ${(match.score * 100).roundToInt()}%"
                    }
                )
            }
            if (result.claude != Answer.NotAsked) {
                Text("Claude", style = MaterialTheme.typography.labelLarge)
                when {
                    claude == null -> Text("No answer for this photo.")
                    claude.isEmpty() -> Text("No plants found.")
                    else -> claude.forEach {
                        Text("${plantName(it.commonName, it.scientificName)}, ${it.confidence.label} confidence")
                    }
                }
            }
            val match = plantNet?.match
            if (match != null && !claude.isNullOrEmpty()) {
                Text(agreement(match, claude).label, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private fun plantName(common: String?, scientific: String) =
    if (common == null || common.equals(scientific, ignoreCase = true)) scientific else "$common ($scientific)"

@Composable
private fun CaptionedPhoto(photo: ImageBitmap, caption: String, modifier: Modifier) {
    Column(modifier) {
        Image(
            bitmap = photo,
            contentDescription = null, // The caption describes it.
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
        )
        Text(caption, style = MaterialTheme.typography.labelSmall)
    }
}

/** Pl@ntNet's free plan asks for this sentence. */
@Composable
private fun PlantNetCredit() {
    val uriHandler = LocalUriHandler.current
    Text(
        "The image-based plant species identification service used, is based on the Pl@ntNet recognition API, " +
            "regularly updated and accessible through the site https://my.plantnet.org/",
        style = MaterialTheme.typography.labelSmall
    )
    TextButton(onClick = { uriHandler.openUri(PLANTNET_SITE) }) { Text("Open Pl@ntNet") }
}
