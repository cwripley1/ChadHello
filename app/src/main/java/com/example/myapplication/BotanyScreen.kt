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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val MAX_SEPARATE_PHOTOS = 10
private const val PLANTNET_SITE = "https://my.plantnet.org/"

private sealed interface Answer<out T> {
    /** No key for this service, or it stopped working partway through. */
    data object NotAsked : Answer<Nothing>
    data object Failed : Answer<Nothing>
    data class Got<T>(val value: T) : Answer<T>
}

private enum class Grouping(val label: String, val help: String) {
    ONE_PLANT(
        "One plant",
        "Choose up to $MAX_PHOTOS_PER_PLANT photos of the same plant: a flower or fruit, a leaf, a branch and the whole plant."
    ),
    SEPARATE("Separate plants", "Choose up to $MAX_SEPARATE_PHOTOS photos, each of a different plant.")
}

private class Choice(val match: PlantNetMatch, val reference: ImageBitmap?)

private class PlantResult(
    val photos: List<ImageBitmap>,
    val plantNet: Answer<List<Choice>>,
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
    var results by remember { mutableStateOf(emptyList<PlantResult>()) }
    var unreadable by remember { mutableStateOf(0) }
    var grouping by rememberSaveable { mutableStateOf(Grouping.ONE_PLANT) }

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

    /** Each inner list is photos of one plant. */
    fun identify(plants: List<List<Uri>>) {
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
                plants.forEachIndexed { index, uris ->
                    if (plantNet == null && claude == null) return@forEachIndexed
                    progress = if (plants.size == 1) "Identifying…" else "Plant ${index + 1} of ${plants.size}…"
                    val photos = uris.mapNotNull { uri ->
                        try {
                            loadPhoto(context, uri)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            unreadable++
                            null
                        }
                    }
                    if (photos.isEmpty()) return@forEachIndexed
                    val jpegs = photos.map { it.jpeg }
                    results = results + coroutineScope {
                        val fromPlantNet = async {
                            ask(plantNet, onStop = { plantNet = null; problems = problems + it }) { service ->
                                service.identify(jpegs)
                                    .map { match -> match to async { match.reference?.let { loadReference(it) } } }
                                    .map { (match, reference) -> Choice(match, reference.await()) }
                            }
                        }
                        val fromClaude = async {
                            ask(claude, onStop = { claude = null; problems = problems + it }) { it.identify(jpegs) }
                        }
                        PlantResult(photos.map { it.thumbnail }, fromPlantNet.await(), fromClaude.await())
                    }
                }
            } finally {
                progress = null
            }
        }
    }

    // The system picker shares only the chosen photos, so the app needs no photo permission.
    // Some older pickers ignore the limit, so each also cuts the list.
    val onePlantPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS_PER_PLANT)
    ) { photos -> if (photos.isNotEmpty()) identify(listOf(photos.take(MAX_PHOTOS_PER_PLANT))) }
    val separatePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_SEPARATE_PHOTOS)
    ) { photos -> if (photos.isNotEmpty()) identify(photos.take(MAX_SEPARATE_PHOTOS).map { listOf(it) }) }

    fun openPicker() {
        val picker = if (grouping == Grouping.ONE_PLANT) onePlantPicker else separatePicker
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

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
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Grouping.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = grouping == option,
                            onClick = { grouping = option },
                            enabled = progress == null,
                            shape = SegmentedButtonDefaults.itemShape(index, Grouping.entries.size)
                        ) { Text(option.label) }
                    }
                }
                Text(grouping.help)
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
                        ". " + if (KeyService.CLAUDE in saved) "Claude also gets your current city and state as a hint." else "",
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
            results.forEach { PlantCard(it) }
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

/** Asks one service about one plant. [onStop] gets the message when the service won't work for any photo. */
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
private fun PlantCard(result: PlantResult) {
    val choices = (result.plantNet as? Answer.Got)?.value
    val claude = (result.claude as? Answer.Got)?.value
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (result.photos.size == 1) "Your photo" else "Your photos", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                result.photos.forEach { SquarePhoto(it, 160.dp) }
            }
            if (result.plantNet != Answer.NotAsked) {
                Text("Pl@ntNet", style = MaterialTheme.typography.labelLarge)
                when {
                    choices == null -> Text("No answer.")
                    choices.isEmpty() -> Text("No plant found.")
                    else -> choices.forEachIndexed { index, choice -> ChoiceRow(index + 1, choice) }
                }
            }
            if (result.claude != Answer.NotAsked) {
                Text("Claude", style = MaterialTheme.typography.labelLarge)
                when {
                    claude == null -> Text("No answer.")
                    claude.isEmpty() -> Text("No plants found.")
                    else -> claude.forEach {
                        Text("${plantName(it.commonName, it.scientificName)}, ${it.confidence.label} confidence")
                    }
                }
            }
            agreementText(choices.orEmpty().map { it.match }, claude.orEmpty())?.let {
                Text(it, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** One of Pl@ntNet's choices, with a photo of that species to compare. */
@Composable
private fun ChoiceRow(number: Int, choice: Choice) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (choice.reference != null) SquarePhoto(choice.reference, 120.dp)
        Column(Modifier.weight(1f)) {
            Text("$number. ${plantName(choice.match.commonName, choice.match.scientificName)}")
            Text("Score ${(choice.match.score * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
            if (choice.reference != null) {
                Text("Photo: ${choice.match.reference?.credit.orEmpty()}", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun plantName(common: String?, scientific: String) =
    if (common == null || common.equals(scientific, ignoreCase = true)) scientific else "$common ($scientific)"

@Composable
private fun SquarePhoto(photo: ImageBitmap, size: Dp) = Image(
    bitmap = photo,
    contentDescription = null, // The text beside or above it describes it.
    contentScale = ContentScale.Crop,
    modifier = Modifier
        .size(size)
        .clip(RoundedCornerShape(8.dp))
)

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
