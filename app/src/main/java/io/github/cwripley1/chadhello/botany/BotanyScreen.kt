package io.github.cwripley1.chadhello.botany

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.cwripley1.chadhello.homes.currentCity
import io.github.cwripley1.chadhello.shared.ApiKeyCard
import io.github.cwripley1.chadhello.shared.ApiKeyStore
import io.github.cwripley1.chadhello.shared.KeyService
import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.signin.AccountStore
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
 * [hasSession] means the user is signed in to this app's server, which can keep their keys and call the services
 * for them. [expired] means that sign-in ran out. Without the server, the keys on this phone are used.
 */
@Composable
fun BotanyScreen(hasSession: Boolean, expired: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyStore = remember { ApiKeyStore(context) }
    val server = remember { ServerBotany(AccountStore(context)::sessionToken) }
    var keys by remember { mutableStateOf<Map<KeyService, String>?>(null) }
    // Null until the server has said which keys it has, and whenever it can't be used.
    var serverKeys by remember { mutableStateOf<Set<KeyService>?>(null) }
    var serverProblem by remember { mutableStateOf<String?>(null) }
    var worked by remember { mutableStateOf(emptySet<KeyService>()) }
    var moving by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<PlantResult?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var unreadable by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        keys = withContext(Dispatchers.IO) {
            // 1.0.16 saved a typed-in city, which is no longer used.
            context.getSharedPreferences("botany", Context.MODE_PRIVATE).edit().clear().apply()
            KeyService.entries.mapNotNull { service -> keyStore.load(service)?.let { service to it } }.toMap()
        }
    }

    LaunchedEffect(hasSession) {
        serverKeys = null
        serverProblem = null
        if (hasSession) {
            try {
                serverKeys = server.keys()
            } catch (e: ServiceException) {
                serverProblem = e.message
            }
        }
    }

    val places = KeyPlaces(keys.orEmpty().keys, serverKeys.takeIf { hasSession }, worked)

    /** Uploads the keys only this phone has. The phone keeps its copy until a plant identifies through the server. */
    fun moveKeys() {
        val phoneKeys = keys.orEmpty()
        problem = null
        moving = true
        scope.launch {
            try {
                for (service in KeyService.entries.filter { it in places.toMove }) {
                    server.saveKey(service, phoneKeys.getValue(service))
                    serverKeys = serverKeys.orEmpty() + service
                }
            } catch (e: ServiceException) {
                problem = e.message
            } finally {
                moving = false
            }
        }
    }

    /** Deletes the phone's copy of each key that has worked through the server, once the server confirms it still has it. */
    fun deletePhoneCopies() {
        problem = null
        moving = true
        scope.launch {
            try {
                val onServer = server.keys()
                serverKeys = onServer
                for (service in places.deletable intersect onServer) {
                    withContext(Dispatchers.IO) { keyStore.clear(service) }
                    keys = keys.orEmpty() - service
                }
            } catch (e: ServiceException) {
                problem = e.message
            } finally {
                moving = false
            }
        }
    }

    fun removeServerKey(service: KeyService) {
        problem = null
        moving = true
        scope.launch {
            try {
                server.deleteKey(service)
                serverKeys = serverKeys.orEmpty() - service
                worked = worked - service
            } catch (e: ServiceException) {
                problem = e.message
            } finally {
                moving = false
            }
        }
    }

    fun saveKey(service: KeyService, key: String) {
        problem = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { keyStore.save(service, key) }
                keys = keys.orEmpty() + (service to key)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = "This phone couldn't store the key securely."
            }
        }
    }

    fun removeKey(service: KeyService) {
        problem = null
        scope.launch {
            withContext(Dispatchers.IO) { keyStore.clear(service) }
            keys = keys.orEmpty() - service
        }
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

    /** Takes photos of one plant. */
    fun identify(uris: List<Uri>) {
        val viaServer = places.onServer
        val plantNet: PlantNetService? =
            if (KeyService.PLANTNET in viaServer) server.plantNet() else keys?.get(KeyService.PLANTNET)?.let { PlantNet(it) }
        val claudeKey = keys?.get(KeyService.CLAUDE)
        val usesClaude = KeyService.CLAUDE in viaServer || claudeKey != null
        result = null
        problem = null
        unreadable = 0
        place = null
        progress = "Identifying…"
        scope.launch {
            try {
                if (usesClaude) place = cityOrNull(context)
                val claude: ClaudeService? =
                    if (KeyService.CLAUDE in viaServer) server.claude(place.orEmpty()) else claudeKey?.let { ClaudePlants(it, place.orEmpty()) }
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
                result?.let { worked = worked + workedThroughServer(it, viaServer) }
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
        if (keys != null) {
            val saved = places.usable
            if (expired) Text(BOTANY_SIGN_IN_AGAIN, style = MaterialTheme.typography.bodySmall)
            serverProblem?.let {
                Text(
                    if (places.phone.isEmpty()) it else "Using the keys on this phone, because your server couldn't be checked. $it",
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (saved.isEmpty()) Text("Find out what a plant is from photos of it. Works best with both keys: Pl@ntNet finds the closest matches and Claude picks one.")
            else {
                Text(
                    "Take up to $MAX_PHOTOS_PER_PLANT photos of one plant, then choose them here:\n" +
                        "1. The whole plant\n" +
                        "2. A branch with leaves\n" +
                        "3. The top of a leaf\n" +
                        "4. The underside of a leaf\n" +
                        "5. A flower or fruit, if it has any",
                    Modifier.fillMaxWidth()
                )
                Button(
                    enabled = progress == null && !moving,
                    onClick = {
                        if (KeyService.CLAUDE in saved && !canLocate(context)) {
                            permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        } else openPicker()
                    }
                ) { Text(progress ?: "Choose photos") }
                Text(
                    "Sends the photos you choose, without their location, to " + destinations(places) +
                        ". " + if (KeyService.CLAUDE in saved) "Claude also gets your current city and state as a hint." else "",
                    style = MaterialTheme.typography.bodySmall
                )
                place?.let { Text("Location hint: $it", style = MaterialTheme.typography.bodySmall) }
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
            if (places.toMove.isNotEmpty()) MoveKeysCard(busy = moving || progress != null, onMove = ::moveKeys)
            if (places.onBoth.isNotEmpty()) PhoneCopyCard(places, busy = moving || progress != null, onDelete = ::deletePhoneCopies)
            KeyService.entries.filter { it !in saved }.forEach { service ->
                ApiKeyCard(service) { saveKey(service, it) }
            }
            KeyService.entries.filter { it in places.onServer }.forEach { service ->
                TextButton(enabled = progress == null && !moving, onClick = { removeServerKey(service) }) {
                    Text("Remove ${service.label} key from your server")
                }
            }
            KeyService.entries.filter { it in places.phone }.forEach { service ->
                TextButton(enabled = progress == null && !moving, onClick = { removeKey(service) }) {
                    Text(if (service in places.onServer) "Remove ${service.label} key from this phone" else "Remove ${service.label} key")
                }
            }
            if (KeyService.PLANTNET in saved) PlantNetCredit()
        }
    }
}

private const val BOTANY_SIGN_IN_AGAIN =
    "Your server sign-in ran out, so Botany uses only keys on this phone. To use your server again, sign out and in again on the Homes tab."

/** The services that answered through the server, which shows their keys work there. */
fun workedThroughServer(result: PlantResult, viaServer: Set<KeyService>): Set<KeyService> = buildSet {
    if (KeyService.PLANTNET in viaServer && result.plantNet is Answer.Got) add(KeyService.PLANTNET)
    if (KeyService.CLAUDE in viaServer && (result.pick is Answer.Got || result.claude is Answer.Got)) add(KeyService.CLAUDE)
}

@Composable
private fun MoveKeysCard(busy: Boolean, onMove: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Keep your keys on your server", style = MaterialTheme.typography.titleMedium)
        Text("Your server can call Pl@ntNet and Claude for you, so your keys needn't stay on this phone.")
        Button(enabled = !busy, onClick = onMove) { Text("Move keys to server") }
        Text(
            "The server checks each key with its service, then keeps it encrypted. This phone keeps its copy until a plant identifies through the server.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

/** Offers to delete the phone's copy of each key, only once it has worked through the server. */
@Composable
private fun PhoneCopyCard(places: KeyPlaces, busy: Boolean, onDelete: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val waiting = KeyService.entries.filter { it in places.onBoth && it !in places.deletable }
        val ready = KeyService.entries.filter { it in places.deletable }
        if (waiting.isNotEmpty()) {
            Text(
                "Your ${waiting.joinToString(" and ") { it.label }} key is on your server now. Identify a plant to check " +
                    "that it works there, then you can delete this phone's copy."
            )
        }
        if (ready.isNotEmpty()) {
            Text("Plant ID works through your server with your ${ready.joinToString(" and ") { it.label }} key.")
            Button(enabled = !busy, onClick = onDelete) {
                Text("Delete ${ready.joinToString(" and ") { it.label }} key from this phone")
            }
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
private fun SquarePhoto(photo: ImageBitmap, modifier: Modifier) = Image(
    bitmap = photo,
    contentDescription = null, // The text near it describes it.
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
