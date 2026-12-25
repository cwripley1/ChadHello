package io.github.cwripley1.chadhello.botany

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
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
import io.github.cwripley1.chadhello.settings.AddKind
import io.github.cwripley1.chadhello.settings.AddHandler
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.ListItem
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.cwripley1.chadhello.homes.currentCity
import io.github.cwripley1.chadhello.shared.ApiKeyCard
import io.github.cwripley1.chadhello.R
import io.github.cwripley1.chadhello.ui.FoldLink
import io.github.cwripley1.chadhello.settings.LocalAppHub
import io.github.cwripley1.chadhello.settings.SettingsContent
import io.github.cwripley1.chadhello.settings.SettingsPart
import io.github.cwripley1.chadhello.settings.rowColors
import io.github.cwripley1.chadhello.shared.KeyService
import io.github.cwripley1.chadhello.shared.OldPhoneKeys
import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.signin.AccountStore
import io.github.cwripley1.chadhello.signin.LocalServerAddress
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PLANTNET_SITE = "https://my.plantnet.org/"

/** What one service said. */
sealed interface Answer<out T> {
    /** No key for this service. */
    data object NotAsked : Answer<Nothing>
    data class Failed(val message: String) : Answer<Nothing>
    data class Got<T>(val value: T) : Answer<T>
}

class Choice(val match: PlantNetMatch, val references: List<Pair<ReferencePhoto, Bitmap>>)

class PlantResult(
    val photos: List<ImageBitmap>,
    /** The same photos as sent, for the report. */
    val jpegs: List<ByteArray>,
    val plantNet: Answer<List<Choice>>,
    /** Claude's pick from Pl@ntNet's choices, or its own answer when there are none to pick from. */
    val pick: Answer<ClaudePick>,
    val claude: Answer<List<PlantMatch>>
)

/**
 * Botany names plants through ChadHello's server, which keeps the user's Pl@ntNet and Claude keys. [needsServer]
 * says why the server can't be used right now, or is null when it can.
 */
@Composable
fun BotanyScreen(needsServer: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val oldKeys = remember { OldPhoneKeys(context) }
    val address = LocalServerAddress.current
    val server = remember { ServerBotany(AccountStore(context)::sessionToken, address) }
    // Keys an older version of the app saved on this phone, which only wait to move to the server.
    var phoneKeys by remember { mutableStateOf<Map<KeyService, String>?>(null) }
    // Null until the server has said which keys it has, and whenever it can't be used.
    var serverKeys by remember { mutableStateOf<Set<KeyService>?>(null) }
    var serverProblem by remember { mutableStateOf<String?>(null) }
    var moving by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<PlantResult?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var unreadable by remember { mutableStateOf(0) }
    // The cards for adding keys, opened from the plus sheet or the Add a key button.
    var showKeys by rememberSaveable { mutableStateOf(false) }
    var tips by rememberSaveable { mutableStateOf(false) }
    var notes by rememberSaveable { mutableStateOf(false) }
    // Photos the camera took, waiting until the user has taken all they want, and the one it's taking now.
    // Both outlast Android closing the app while the camera is open.
    var taken by rememberSaveable(saver = uriListSaver) { mutableStateOf(emptyList<Uri>()) }
    var shooting by rememberSaveable { mutableStateOf<Uri?>(null) }
    var noCamera by remember { mutableStateOf(false) }
    // What to open once Android has asked for location: "camera" or "picker".
    var afterLocation by rememberSaveable { mutableStateOf<String?>(null) }
    AddHandler(AddKind.PLANT_KEY) { showKeys = true }

    /** Deletes the phone's old copy of each key the server says it has. The server checked each one with its service. */
    suspend fun dropMovedKeys(onServer: Set<KeyService>) {
        val moved = phoneKeys.orEmpty().keys intersect onServer
        if (moved.isEmpty()) return
        withContext(Dispatchers.IO) { moved.forEach(oldKeys::clear) }
        phoneKeys = phoneKeys.orEmpty() - moved
    }

    LaunchedEffect(Unit) {
        phoneKeys = withContext(Dispatchers.IO) {
            // 1.0.16 saved a typed-in city, which is no longer used.
            context.getSharedPreferences("botany", Context.MODE_PRIVATE).edit().clear().apply()
            oldKeys.load()
        }
        withContext(Dispatchers.IO) { deleteOldCameraPhotos(context, taken + listOfNotNull(shooting)) }
    }

    LaunchedEffect(needsServer, phoneKeys == null) {
        serverKeys = null
        serverProblem = null
        if (needsServer == null && phoneKeys != null) {
            try {
                server.keys().also { serverKeys = it }.let { dropMovedKeys(it) }
            } catch (e: ServiceException) {
                serverProblem = e.message
            }
        }
    }

    val saved = serverKeys.orEmpty()
    val toMove = if (serverKeys == null) emptySet() else phoneKeys.orEmpty().keys - saved

    /** Runs one change to the server's keys at a time, and shows what went wrong, if anything. */
    fun change(action: suspend () -> Unit) {
        problem = null
        moving = true
        scope.launch {
            try {
                action()
            } catch (e: ServiceException) {
                problem = e.message
            } finally {
                moving = false
            }
        }
    }

    /** Moves the old keys on this phone to the server, then deletes each one the server says it has. */
    fun moveKeys() = change {
        val keys = phoneKeys.orEmpty()
        try {
            for (service in KeyService.entries.filter { it in toMove }) server.saveKey(service, keys.getValue(service))
        } finally {
            server.keys().also { serverKeys = it }.let { dropMovedKeys(it) }
        }
    }

    fun saveKey(service: KeyService, key: String) = change {
        server.saveKey(service, key)
        serverKeys = serverKeys.orEmpty() + service
    }

    fun removeKey(service: KeyService) = change {
        server.deleteKey(service)
        serverKeys = serverKeys.orEmpty() - service
    }

    fun removeOldKey(service: KeyService) = change {
        withContext(Dispatchers.IO) { oldKeys.clear(service) }
        phoneKeys = phoneKeys.orEmpty() - service
    }

    // What Settings shows under Connections: each plant ID key and whether the server has it.
    SettingsContent(SettingsPart.PLANT_CONNECTIONS) {
        PlantConnections(if (needsServer == null) serverKeys else null, busy = moving || progress != null, onRemove = ::removeKey)
    }

    fun shareReport(report: PlantResult) {
        problem = null
        sharing = true
        scope.launch {
            try {
                sharePlantReport(context, writePlantReport(context, report, place))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = "Couldn't make the PDF."
            } finally {
                sharing = false
            }
        }
    }

    /** Takes photos of one plant. [fromCamera] photos are deleted once they're loaded, since only their copies are sent. */
    fun identify(uris: List<Uri>, fromCamera: Boolean = false) {
        val plantNet: PlantNetService? = if (KeyService.PLANTNET in saved) server.plantNet() else null
        val usesClaude = KeyService.CLAUDE in saved
        result = null
        problem = null
        unreadable = 0
        place = null
        progress = "Identifying…"
        scope.launch {
            try {
                if (usesClaude) place = cityOrNull(context)
                val claude: ClaudeService? = if (usesClaude) server.claude(place.orEmpty()) else null
                val photos = try {
                    uris.mapNotNull { uri ->
                        try {
                            loadPhoto(context, uri)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            unreadable++
                            null
                        }
                    }
                } finally {
                    if (fromCamera) withContext(Dispatchers.IO) { deleteCameraPhotos(context, uris) }
                }
                if (photos.isEmpty()) return@launch
                val jpegs = photos.map { it.jpeg }
                val thumbnails = photos.map { it.thumbnail }
                val fromPlantNet = ask(plantNet) { service ->
                    service.identify(jpegs).map { Choice(it, loadReferences(it)) }
                }
                val choices = (fromPlantNet as? Answer.Got)?.value.orEmpty()
                // Show Pl@ntNet's choices while Claude is still looking.
                result = PlantResult(thumbnails, jpegs, fromPlantNet, Answer.NotAsked, Answer.NotAsked)
                result = if (choices.isEmpty()) {
                    PlantResult(thumbnails, jpegs, fromPlantNet, Answer.NotAsked, ask(claude) { it.identify(jpegs) })
                } else {
                    val pick = ask(claude) { service ->
                        service.pick(jpegs, choices.map { choice ->
                            PickChoice(choice.match.scientificName, choice.references.map { (_, photo) -> photo.toJpeg() })
                        })
                    }
                    PlantResult(thumbnails, jpegs, fromPlantNet, pick, Answer.NotAsked)
                }
            } finally {
                progress = null
            }
        }
    }

    // The system picker shares only the chosen photos, so the app needs no photo permission.
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS_PER_PLANT)
    ) { photos ->
        // Some older pickers ignore the limit.
        if (photos.isNotEmpty()) identify(photos.take(MAX_PHOTOS_PER_PLANT))
    }

    fun openPicker() {
        noCamera = false
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    // The phone's camera app saves each photo into a file in the app's cache (CameraPhotos.kt).
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { _ ->
        val uri = shooting ?: return@rememberLauncherForActivityResult
        shooting = null
        if (hasPhoto(context, uri)) taken = taken + uri else deleteCameraPhotos(context, listOf(uri))
    }

    fun openCamera() {
        noCamera = false
        val uri = newCameraPhoto(context)
        shooting = uri
        try {
            camera.launch(uri)
        } catch (_: ActivityNotFoundException) {
            shooting = null
            deleteCameraPhotos(context, listOf(uri))
            noCamera = true
        }
    }

    fun startOver() {
        deleteCameraPhotos(context, taken)
        taken = emptyList()
    }

    // Works without it too, so the camera or picker opens whatever the answer is.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        when (afterLocation) {
            "camera" -> openCamera()
            "picker" -> openPicker()
        }
        afterLocation = null
    }

    /** Asks for location first when Claude gets the city as a hint, then opens [next]: "camera" or "picker". */
    fun askLocationThen(next: String) {
        if (KeyService.CLAUDE in saved && !canLocate(context)) {
            afterLocation = next
            permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        } else if (next == "camera") openCamera() else openPicker()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (needsServer != null) {
            Text("Find out what a plant is from photos of it.")
            Text(needsServer, color = MaterialTheme.colorScheme.error)
            if (phoneKeys.orEmpty().isNotEmpty()) {
                Text("This phone still has your keys from an older version of the app. Once you're signed in, you can move them to your server.")
            }
        } else if (serverKeys == null) {
            Text(serverProblem ?: "Checking your server…", color = if (serverProblem == null) Color.Unspecified else MaterialTheme.colorScheme.error)
        } else {
            PhotoArea(
                hasKeys = saved.isNotEmpty(),
                progress = progress,
                enabled = progress == null && !moving,
                taken = taken,
                noCamera = noCamera,
                // Location is asked once, before the first photo.
                onTake = { if (taken.isEmpty()) askLocationThen("camera") else openCamera() },
                onChoose = { askLocationThen("picker") },
                onIdentify = {
                    val photos = taken
                    taken = emptyList()
                    identify(photos, fromCamera = true)
                },
                onStartOver = ::startOver,
                onAddKey = { showKeys = true }
            )
            if (saved.isNotEmpty()) {
                // The two links and their notes sit together, without the screen's wider gaps between them.
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FoldLink(if (tips) "Hide which photos work best" else "Which photos work best", tips) { tips = !tips }
                    if (tips) Text(
                        "Take or choose up to $MAX_PHOTOS_PER_PLANT photos of one plant:\n" +
                            "1. The whole plant\n" +
                            "2. A branch with leaves\n" +
                            "3. The top of a leaf\n" +
                            "4. The underside of a leaf\n" +
                            "5. A flower or fruit, if it has any",
                        Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp)
                    )
                    FoldLink(if (notes) "Hide where your photos are sent" else "Where your photos are sent", notes) { notes = !notes }
                    if (notes) Text(
                        "Sends the photos you take or choose, without their location, to " + destinations(saved) +
                            ". " + if (KeyService.CLAUDE in saved) "Claude also gets your current city and state as a hint." else "",
                        Modifier.padding(start = 4.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                place?.let { Text("Location hint: $it", style = MaterialTheme.typography.bodySmall) }
                KeyService.entries.filter { it !in saved && it !in toMove }.forEach { missing ->
                    if (!showKeys) TextButton(onClick = { showKeys = true }) { Text("Add your ${missing.label} key too") }
                }
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (unreadable > 0) Text("Photos that couldn't be opened: $unreadable", color = MaterialTheme.colorScheme.error)
            result?.let {
                Text(
                    "Either one can be wrong. Don't eat or handle a plant based on this.",
                    style = MaterialTheme.typography.bodySmall
                )
                PlantCard(it)
                Button(enabled = progress == null && !sharing, onClick = { shareReport(it) }) {
                    Text(if (sharing) "Making PDF…" else "Share PDF report")
                }
                Text(
                    "The report includes your photos and city, but never your keys.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (toMove.isNotEmpty()) MoveKeysCard(toMove, busy = moving || progress != null, onMove = ::moveKeys, onRemove = ::removeOldKey)
            if (showKeys) KeyService.entries.filter { it !in saved && it !in toMove }.forEach { service ->
                ApiKeyCard(service) { saveKey(service, it) }
            }
            if (KeyService.PLANTNET in saved) PlantNetCredit()
        }
    }
}

/** Moves the keys an older version of the app saved on this phone. */
@Composable
private fun MoveKeysCard(keys: Set<KeyService>, busy: Boolean, onMove: () -> Unit, onRemove: (KeyService) -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val names = KeyService.entries.filter { it in keys }.joinToString(" and ") { it.label }
        Text("Move your keys to your server", style = MaterialTheme.typography.titleMedium)
        Text("Botany now uses only keys kept on your server. This phone still has your $names key from an older version of the app.")
        Button(enabled = !busy, onClick = onMove) { Text("Move keys to server") }
        Text(
            "The server checks each key with its service, then keeps it encrypted. This phone deletes its copy once the server has it.",
            style = MaterialTheme.typography.bodySmall
        )
        KeyService.entries.filter { it in keys }.forEach { service ->
            TextButton(enabled = !busy, onClick = { onRemove(service) }) { Text("Delete ${service.label} key from this phone instead") }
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

private suspend fun <S : Any, T> ask(service: S?, question: suspend (S) -> T): Answer<T> {
    if (service == null) return Answer.NotAsked
    return try {
        Answer.Got(question(service))
    } catch (e: CancellationException) {
        throw e
    } catch (e: ServiceException) {
        Answer.Failed(e.message.orEmpty())
    } catch (_: Exception) {
        Answer.Failed("No answer. Try again.")
    }
}

private suspend fun loadReferences(match: PlantNetMatch): List<Pair<ReferencePhoto, Bitmap>> = coroutineScope {
    match.references.map { reference -> async { loadReference(reference)?.let { reference to it } } }
        .awaitAll().filterNotNull()
}

private suspend fun Bitmap.toJpeg(): ByteArray = withContext(Dispatchers.IO) {
    ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

@Composable
private fun PlantCard(result: PlantResult) {
    val choices = (result.plantNet as? Answer.Got)?.value
    val pick = (result.pick as? Answer.Got)?.value
    val claude = (result.claude as? Answer.Got)?.value
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (pick != null) PickSummary(pick, choices.orEmpty())
            if (result.pick is Answer.Failed) {
                SectionTitle("Claude's pick")
                ProblemText(result.pick)
            }
            if (result.claude != Answer.NotAsked) {
                SectionTitle("Claude")
                when {
                    claude == null -> ProblemText(result.claude)
                    claude.isEmpty() -> Text("No plant recognized.")
                    else -> claude.forEach {
                        Text("${plantName(it.commonName, it.scientificName)}, ${it.confidence.label} confidence")
                    }
                }
            }
            SectionTitle("Your photos (${result.photos.size})")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                result.photos.forEach { SquarePhoto(it, Modifier.weight(1f)) }
                // Keeps one or two photos from filling the screen.
                repeat(3 - result.photos.size) { Spacer(Modifier.weight(1f)) }
            }
            if (result.plantNet != Answer.NotAsked) {
                SectionTitle("Pl@ntNet's closest matches")
                when {
                    choices == null -> ProblemText(result.plantNet)
                    choices.isEmpty() -> Text("No plant found.")
                    else -> choices.forEachIndexed { index, choice -> ChoiceItem(index, choice, picked = pick?.choice == index) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.labelLarge)

@Composable
private fun PickSummary(pick: ClaudePick, choices: List<Choice>) {
    val match = pick.choice?.let { choices.getOrNull(it) }?.match
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("Claude's pick, ${pick.confidence.label} confidence")
        Text(
            match?.let { headline(pick, it) } ?: "None of Pl@ntNet's matches",
            style = MaterialTheme.typography.headlineSmall
        )
        if (match != null) {
            Text(match.scientificName, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
        }
        if (pick.reason.isNotEmpty()) Text(pick.reason)
        if (pick.nextPhoto.isNotEmpty()) {
            Text("To be more sure: ${pick.nextPhoto}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ProblemText(answer: Answer<*>) =
    Text((answer as? Answer.Failed)?.message.orEmpty(), color = MaterialTheme.colorScheme.error)

/** One of Pl@ntNet's choices, with photos of that species to compare. */
@Composable
private fun ChoiceItem(index: Int, choice: Choice, picked: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${index + 1}. ${plantName(choice.match.commonName, choice.match.scientificName)}")
        Text(
            "Score ${(choice.match.score * 100).roundToInt()}%" + if (picked) ", Claude's pick" else "",
            style = MaterialTheme.typography.bodySmall,
            color = if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choice.references.forEach { (reference, photo) ->
                Column(Modifier.weight(1f)) {
                    SquarePhoto(remember(photo) { photo.asImageBitmap() }, Modifier)
                    Text("${partLabel(reference.part)}: ${reference.credit}", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (choice.references.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

fun plantName(common: String?, scientific: String) =
    if (common == null || common.equals(scientific, ignoreCase = true)) scientific else "$common ($scientific)"

@Composable
private fun SquarePhoto(photo: ImageBitmap, modifier: Modifier, description: String? = null) = Image(
    bitmap = photo,
    contentDescription = description, // Usually null, because the text near it describes it.
    contentScale = ContentScale.Crop,
    modifier = modifier
        .fillMaxWidth()
        .aspectRatio(1f)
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

/** Settings' rows for the Pl@ntNet and Claude keys. [onServer] is null until the server says which keys it has. */
@Composable
private fun PlantConnections(onServer: Set<KeyService>?, busy: Boolean, onRemove: (KeyService) -> Unit) {
    val hub = LocalAppHub.current
    KeyService.entries.forEach { service ->
        val saved = onServer?.contains(service)
        ListItem(
            headlineContent = { Text(service.label) },
            supportingContent = { Text(when (saved) { true -> "Key saved on your server"; false -> "Not added"; null -> "Sign in to see it" }) },
            leadingContent = { Icon(painterResource(R.drawable.ic_plant), contentDescription = null) },
            trailingContent = {
                when (saved) {
                    true -> TextButton(enabled = !busy, onClick = { onRemove(service) }) { Text("Remove") }
                    false -> TextButton(enabled = !busy, onClick = { hub.adding = true }) { Text("Add") }
                    null -> Unit
                }
            },
            colors = rowColors()
        )
    }
}

/** Keeps Android's photo addresses across Android closing the app, such as while the camera is open. */
private val uriListSaver = listSaver<androidx.compose.runtime.MutableState<List<Uri>>, String>(
    save = { state -> state.value.map(Uri::toString) },
    restore = { saved -> mutableStateOf(saved.map(Uri::parse)) }
)

/**
 * The tab's main part: one big area for taking or choosing photos, or, with no keys yet, for adding one. Once the
 * camera has taken a photo, the area shows the [taken] photos until the user identifies them or starts over.
 */
@Composable
private fun PhotoArea(
    hasKeys: Boolean,
    progress: String?,
    enabled: Boolean,
    taken: List<Uri>,
    noCamera: Boolean,
    onTake: () -> Unit,
    onChoose: () -> Unit,
    onIdentify: () -> Unit,
    onStartOver: () -> Unit,
    onAddKey: () -> Unit
) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_plant), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
            Text("What plant is this?", style = MaterialTheme.typography.titleLarge)
            when {
                !hasKeys -> {
                    Text(
                        "Find out what a plant is from photos of it. Works best with both keys: Pl@ntNet finds the closest matches and Claude picks one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(onClick = onAddKey) { Text("Add a key") }
                }
                taken.isEmpty() -> {
                    Text(progress ?: "Find out from photos of it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(enabled = enabled, onClick = onTake, modifier = Modifier.fillMaxWidth()) {
                        ButtonIcon(R.drawable.ic_photo_camera)
                        Text("Take a photo")
                    }
                    OutlinedButton(enabled = enabled, onClick = onChoose, modifier = Modifier.fillMaxWidth()) {
                        ButtonIcon(R.drawable.ic_photo_library)
                        Text("Choose photos")
                    }
                }
                else -> {
                    Text(
                        "${taken.size} of $MAX_PHOTOS_PER_PLANT photos taken",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TakenPhotos(taken)
                    Button(enabled = enabled, onClick = onIdentify, modifier = Modifier.fillMaxWidth()) { Text("Identify plant") }
                    if (taken.size < MAX_PHOTOS_PER_PLANT) {
                        OutlinedButton(enabled = enabled, onClick = onTake, modifier = Modifier.fillMaxWidth()) {
                            ButtonIcon(R.drawable.ic_photo_camera)
                            Text("Take another")
                        }
                    }
                    TextButton(enabled = enabled, onClick = onStartOver) { Text("Start over") }
                }
            }
            if (noCamera) Text("This phone has no camera app to take a photo with.", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ButtonIcon(icon: Int) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
}

/** The camera's photos while they wait, in five slots so they keep their size as more are taken. */
@Composable
private fun TakenPhotos(taken: List<Uri>) {
    val context = LocalContext.current
    val thumbnails by produceState(emptyMap<Uri, ImageBitmap>(), taken) {
        val shown = value
        value = buildMap {
            for (uri in taken) {
                val photo = shown[uri] ?: try {
                    loadThumbnail(context, uri)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null // Shows an empty slot. Identifying it then counts it as a photo that couldn't be opened.
                }
                if (photo != null) put(uri, photo)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        taken.forEachIndexed { index, uri ->
            val photo = thumbnails[uri]
            if (photo != null) SquarePhoto(photo, Modifier.weight(1f), "Taken photo ${index + 1}")
            else Surface(Modifier.weight(1f).aspectRatio(1f), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {}
        }
        repeat(MAX_PHOTOS_PER_PLANT - taken.size) { Spacer(Modifier.weight(1f)) }
    }
}
