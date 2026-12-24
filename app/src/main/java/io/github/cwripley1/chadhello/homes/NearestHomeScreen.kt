package io.github.cwripley1.chadhello.homes

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresPermission
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.cwripley1.chadhello.Greeting
import io.github.cwripley1.chadhello.signin.SignInButton
import io.github.cwripley1.chadhello.signin.SignedIn
import io.github.cwripley1.chadhello.update.ShareAppButton
import io.github.cwripley1.chadhello.update.UpdateCard
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class NearbyHome(val home: Home, val schools: List<HomeSchool>)

private data class NearbyAddress(val address: AndroidAddress, val schools: List<HomeSchool>)

private data class Results(
    val accuracyMeters: Float,
    val homes: Result<List<NearbyHome>>,
    val androidAddress: Result<NearbyAddress?>
)

@Composable
fun NearestHomeScreen(name: String?, expired: Boolean, onSignedIn: suspend (SignedIn) -> Unit, onSignOut: () -> Unit, modifier: Modifier = Modifier) {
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
        Greeting(name)
        if (expired) Text("Your sign-in has expired. Please sign in again.", textAlign = TextAlign.Center)
        if (name == null || expired) SignInButton(onSignedIn)
        if (name != null) TextButton(onClick = onSignOut) { Text("Sign out") }
        ShareAppButton()
        UpdateCard()
        AddressSearch()
        HorizontalDivider()
        Button(
            enabled = !searching,
            onClick = {
                val fine = Manifest.permission.ACCESS_FINE_LOCATION
                if (ContextCompat.checkSelfPermission(context, fine) == PackageManager.PERMISSION_GRANTED) search()
                else permissionLauncher.launch(arrayOf(fine, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        ) { Text(if (searching) "Finding…" else "Find nearest home") }
        Text(
            "When you tap, sends your location to the City of Phoenix parcel map and Android's address service, " +
                "and where the app has no zone map, to the federal school search.",
            style = MaterialTheme.typography.bodySmall
        )
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        results?.let { ResultsList(it) }
    }
}

private enum class Source(val label: String) { PARCEL_MAP("Parcel map"), ANDROID("Android address") }

@Composable
private fun ResultsList(results: Results) {
    var source by rememberSaveable { mutableStateOf(Source.PARCEL_MAP) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Source.entries.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = source == option,
                    onClick = { source = option },
                    shape = SegmentedButtonDefaults.itemShape(index, Source.entries.size)
                ) { Text(option.label) }
            }
        }
        Text(
            "Location accurate to about ${feet(results.accuracyMeters.toDouble())}",
            style = MaterialTheme.typography.bodySmall
        )
        when (source) {
            Source.PARCEL_MAP -> ParcelMapResults(results)
            Source.ANDROID -> AndroidAddressResult(results)
        }
    }
}

@Composable
private fun ParcelMapResults(results: Results) {
    var expandedApn by remember(results) { mutableStateOf<String?>(null) }
    results.homes.fold(
        onSuccess = { homes ->
            if (homes.isEmpty()) Text("No single-family homes found nearby. This map may not cover areas outside Phoenix.")
            homes.forEach { nearby ->
                val apn = nearby.home.apn
                HomeCard(nearby, expanded = apn == expandedApn) { expandedApn = if (apn == expandedApn) null else apn }
            }
        },
        onFailure = { Text("Couldn't reach the parcel map: ${it.message}") }
    )
}

@Composable
private fun AndroidAddressResult(results: Results) {
    var expanded by remember(results) { mutableStateOf(false) }
    results.androidAddress.fold(
        onSuccess = { nearby ->
            if (nearby == null) Text("No address found.")
            else AddressCard(
                street = nearby.address.street,
                area = nearby.address.area,
                distanceMeters = nearby.address.distanceMeters,
                schools = nearby.schools,
                links = listOfNotNull(nearby.address.zillowUrl?.let { "Zillow" to it }),
                expanded = expanded
            ) { expanded = !expanded }
        },
        onFailure = { Text("Couldn't look up the address: ${it.message}") }
    )
}

@Composable
private fun HomeCard(nearby: NearbyHome, expanded: Boolean, onClick: () -> Unit) {
    val home = nearby.home
    AddressCard(
        street = home.street,
        area = "${home.city}, AZ ${home.zip}",
        distanceMeters = home.distanceMeters,
        schools = nearby.schools,
        links = listOf("Zillow" to home.zillowUrl, "County record" to home.countyUrl),
        expanded = expanded,
        onClick = onClick
    )
}

/** An address that expands to show its schools and [links]. A null [distanceMeters] leaves the distance out. */
@Composable
fun AddressCard(
    street: String,
    area: String,
    distanceMeters: Double?,
    schools: List<HomeSchool>,
    links: List<Pair<String, String>>,
    expanded: Boolean,
    onClick: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
    ) {
        Column(
            Modifier
                .animateContentSize()
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(street, style = MaterialTheme.typography.titleMedium)
                    if (area.isNotEmpty()) Text(area, style = MaterialTheme.typography.bodyMedium)
                }
                if (distanceMeters != null) Text(
                    if (distanceMeters == 0.0) "You're here" else "${feet(distanceMeters)} away",
                    style = MaterialTheme.typography.labelLarge
                )
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                SchoolList(schools)
                Row {
                    links.forEach { (label, url) ->
                        TextButton(onClick = { uriHandler.openUri(url) }) { Text(label) }
                    }
                }
            } else {
                Text(
                    "Show schools",
                    Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun SchoolList(schools: List<HomeSchool>) {
    if (schools.isEmpty()) {
        Text("Couldn't find public schools near here. Check your connection and try again.")
        return
    }
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        districtText(schools)?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        schools.forEach { (level, assigned, rating, nearest, stats, _, reach) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(level, style = MaterialTheme.typography.labelMedium)
                    Text(assigned?.name ?: nearest?.school?.name ?: "Not covered here")
                    val note = if (assigned != null) assigned.note else nearest?.let { nearestNote(level, reach, miles(it.distanceMeters)) }
                    note?.let {
                        val sure = assigned == null && reach == Reach.ONLY_IN_DISTRICT
                        Text(
                            it, style = MaterialTheme.typography.bodySmall,
                            color = if (sure) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                        )
                    }
                    if (assigned != null || nearest != null) {
                        if (assigned != null || nearest?.school?.hasStateNumbers == true) {
                            Text(mathText(stats), style = MaterialTheme.typography.bodySmall)
                            Text(lunchText(stats), style = MaterialTheme.typography.bodySmall)
                        }
                        Text(racesText(stats), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (assigned != null) ScoreBadge(rating)
                else nearest?.let {
                    TextButton(onClick = { uriHandler.openUri(it.school.greatSchoolsUrl(level)) }) { Text("See score") }
                }
            }
        }
        val hasStateNumbers = schools.any { it.assigned != null || it.nearest?.school?.hasStateNumbers == true }
        if (hasStateNumbers) {
            Text(
                "Math: students passing state tests; the state average is $STATE_PASSING_MATH%. Lunch: students who qualify " +
                    "for free or reduced-price meals; \"est.\" is a state estimate. Arizona Department of Education, 2024-25. " +
                    "Students by race: federal data, 2024-25.",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            Text(
                "Math and lunch numbers cover only Arizona. \"See score\" lists GreatSchools' nearest schools " +
                    "first, so check that the name matches.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (schools.any { it.assigned != null }) {
            Text(
                "2027-28 zones from Kyrene and Tempe Union maps; confirm with the district. " +
                    "Scores: GreatSchools, Nov 2026.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (schools.any { it.assigned == null && it.nearest != null }) {
            Text(
                "Districts and schools from 2024-25 federal data, with distances in a straight line. Charter schools aren't shown. " +
                    "Some may have closed or may not serve this address.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun ScoreBadge(rating: Int?) {
    val (background, text) = when (rating?.let(::scoreLevel)) {
        ScoreLevel.HIGH -> Color(0xFF2E7D32) to Color.White
        ScoreLevel.MEDIUM -> Color(0xFFFFA726) to Color.Black
        ScoreLevel.LOW -> Color(0xFFC62828) to Color.White
        null -> MaterialTheme.colorScheme.outlineVariant to MaterialTheme.colorScheme.onSurface
    }
    Surface(Modifier.padding(start = 12.dp), shape = RoundedCornerShape(8.dp), color = background, contentColor = text) {
        Text(
            rating?.let { "$it/10" } ?: "No score",
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge
        )
    }
}

private fun feet(meters: Double) = "${(meters * 3.28084).roundToInt()} ft"

private fun miles(meters: Double) = String.format(Locale.US, "%.1f mi", meters / 1609.344)

/** Runs both lookups at once; one failing doesn't hide the other. Null means no location fix. */
@RequiresPermission(Manifest.permission.ACCESS_FINE_LOCATION)
private suspend fun findAddresses(context: Context): Results? {
    val location = currentLocation(context) ?: return null
    val point = GeoPoint(location.latitude, location.longitude)
    return coroutineScope {
        val finder = async { attempt { loadSchoolFinder(context) } }
        val homes = async {
            attempt {
                nearestHomes(point)
                    .map { home -> async { NearbyHome(home, finder.await().getOrThrow().schoolsAnywhere(home.center)) } }
                    .awaitAll()
            }
        }
        val address = async {
            attempt {
                geocoderAddress(context, point)?.let {
                    NearbyAddress(it, finder.await().getOrThrow().schoolsAnywhere(it.point))
                }
            }
        }
        Results(location.accuracy, homes.await(), address.await())
    }
}

suspend fun loadSchoolFinder(context: Context) = SchoolFinder(
    SchoolZones.parse(readAsset(context, "school_zones.txt")),
    parseRatings(readAsset(context, "school_ratings.csv")),
    parseSchoolLocations(readAsset(context, "school_locations.csv")),
    parseStateNumbers(readAsset(context, "arizona_schools.csv"))
)

private suspend fun readAsset(context: Context, name: String): String = withContext(Dispatchers.IO) {
    context.assets.open(name).bufferedReader().use { it.readText() }
}

private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
