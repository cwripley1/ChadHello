package io.github.cwripley1.chadhello.homes

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.roundToInt

// The same federal data as assets/school_locations.csv, searched live for the rest of the country.
private const val SCHOOLS_URL =
    "https://nces.ed.gov/opengis/rest/services/K12_School_Locations/EDGE_ADMINDATA_PUBLICSCH_2425/MapServer/1/query"
// Official district boundaries for the same school year. Layer 1 is the only one.
private const val DISTRICTS_URL =
    "https://nces.ed.gov/opengis/rest/services/School_District_Boundaries/EDGE_SCHOOLDISTRICT_TL25_SY2425/MapServer/1/query"
private const val OPEN_NEIGHBORHOOD_SCHOOLS =
    "CHARTER_TEXT<>'Yes' AND SCHOOL_TYPE_TEXT='Regular School' AND VIRTUAL<>'Full Virtual' AND " +
        "SY_STATUS_TEXT NOT IN ('Closed','Inactive','Future') AND GSLO NOT IN ('M','N') AND GSHI NOT IN ('PK','KG')"
private const val SCHOOL_FIELDS = "NCESSCH,LEAID,SCH_NAME,LSTATE,GSLO,GSHI,G01,G07,G10,LATCOD,LONCOD,AS,TR,WH,HI,BL,AM,HP"
private const val METERS_PER_MILE = 1609.344

/** A school district and the grades it runs. [id] matches the district ID in school records, with a few exceptions. */
data class SchoolDistrict(val id: String, val name: String, val grades: IntRange)

/**
 * Schools for a home anywhere in the US: the assigned ones where the app has zone maps, or else the nearest in the
 * home's own district. Falls back to the nearest in any district when the district can't be matched.
 */
suspend fun SchoolFinder.schoolsAnywhere(point: GeoPoint): List<HomeSchool> {
    val offline = schoolsFor(point)
    if (offline.isNotEmpty() && offline.all { it.assigned != null }) return offline
    val districts = orNull { districtsAt(point) }.orEmpty()
    val inDistricts = if (districts.isEmpty()) emptyList() else orNull { schoolsIn(districts) }.orEmpty()
    var live = districtSchools(point, districts, inDistricts)
    // The offline list already has the nearest ones in the Phoenix area.
    if (offline.isEmpty() && live.any { it.nearest == null }) {
        live = live.withNearest(orNull { nearestSchoolsLive(point) } ?: NearestSchools(null, null, null))
        if (live.all { it.nearest == null }) return emptyList()
    }
    return combine(offline, live)
}

private suspend fun <T> orNull(search: suspend () -> T): T? = try {
    search()
} catch (_: IOException) {
    null
}

/** One entry per level, with no school where the home's district has none on record. */
fun districtSchools(from: GeoPoint, districts: List<SchoolDistrict>, schools: List<SchoolLocation>): List<HomeSchool> =
    listOf("Elementary" to 1, "Middle" to 7, "High" to 10).map { (level, grade) ->
        // Some places have separate elementary and high school districts.
        val district = districts.firstOrNull { grade in it.grades }
        val listed = schools.filter { district != null && it.districtId == district.id && grade in it.grades }
        val teaching = mainSchools(listed, grade)
        // Many high schools list grade 7 or 8 for students taking classes early, but some districts really have a 7-12 school.
        val usual = if (level == "Middle") teaching.filter { it.grades.last <= 9 }.ifEmpty { teaching } else teaching
        val nearest = usual.map { NearbySchool(it, distanceMeters(from, it.point)) }.minByOrNull { it.distanceMeters }
        val reach = when {
            nearest == null -> Reach.ANY_DISTRICT
            // A small program left out above still counts here, so this is never an overstatement.
            listed.count { it.students[grade] != 0 } == 1 -> Reach.ONLY_IN_DISTRICT
            else -> Reach.HOME_DISTRICT
        }
        HomeSchool(level, null, null, nearest, nearest?.school?.stats, district?.name, reach)
    }

private fun List<HomeSchool>.withNearest(any: NearestSchools): List<HomeSchool> =
    zip(listOf(any.elementary, any.middle, any.high)) { school, nearest ->
        if (school.nearest != null) school else school.copy(nearest = nearest, stats = nearest?.school?.stats)
    }

/** The districts a point is in: usually one, or two where high schools have their own. */
private suspend fun districtsAt(point: GeoPoint): List<SchoolDistrict> = parseDistricts(
    query(
        DISTRICTS_URL,
        "geometry" to "${point.lon},${point.lat}",
        "geometryType" to "esriGeometryPoint",
        "spatialRel" to "esriSpatialRelIntersects",
        "inSR" to "4326",
        "outFields" to "GEOID,NAME,LOGRADE,HIGRADE"
    )
)

fun parseDistricts(json: String): List<SchoolDistrict> {
    try {
        return JSONObject(json).getJSONArray("features").let { features ->
            (0 until features.length()).map { features.getJSONObject(it).getJSONObject("attributes") }
        }.mapNotNull {
            val id = it.getString("GEOID")
            val low = grade(it.optString("LOGRADE"))
            val high = grade(it.optString("HIGRADE"))
            // The ID goes into the next search, so it has to be only digits.
            if (low == null || high == null || !Regex("[0-9]{7}").matches(id)) null
            else SchoolDistrict(id, it.getString("NAME").trim().replace("Independent School District", "ISD"), low..high)
        }
    } catch (_: JSONException) {
        throw IOException("Unexpected answer from the district search")
    }
}

/** Every open neighborhood school in the districts. The largest district is well under the server's limit of 2,000. */
private suspend fun schoolsIn(districts: List<SchoolDistrict>): List<SchoolLocation> {
    val ids = districts.map { it.id }.sorted()
    // Nearby homes are usually in the same districts, so this saves asking again for each one.
    return schoolsLock.withLock {
        lastSchools?.takeIf { it.first == ids }?.second ?: parseNationalSchools(
            query(
                SCHOOLS_URL,
                "where" to "LEAID IN (${ids.joinToString(",") { "'$it'" }}) AND $OPEN_NEIGHBORHOOD_SCHOOLS",
                "outFields" to SCHOOL_FIELDS
            )
        ).also { lastSchools = ids to it }
    }
}

private val schoolsLock = Mutex()
private var lastSchools: Pair<List<String>, List<SchoolLocation>>? = null

/** Starts close to home and widens until it finds every level. Finds what it can within about 40 miles. */
private suspend fun nearestSchoolsLive(from: GeoPoint): NearestSchools {
    var nearest = NearestSchools(null, null, null)
    for (miles in listOf(3, 10, 40)) {
        nearest = nearestSchools(from, parseNationalSchools(schoolsWithin(from, miles)))
        // The search area is a box, so a school past its edge could be closer than one found in a corner.
        val farthest = listOf(nearest.elementary, nearest.middle, nearest.high)
            .maxOf { it?.distanceMeters ?: Double.MAX_VALUE }
        if (farthest <= miles * METERS_PER_MILE) break
    }
    return nearest
}

private suspend fun schoolsWithin(from: GeoPoint, miles: Int): String {
    val dLat = miles * METERS_PER_MILE / METERS_PER_DEGREE
    val dLon = dLat / cos(Math.toRadians(from.lat))
    return query(
        SCHOOLS_URL,
        "where" to OPEN_NEIGHBORHOOD_SCHOOLS,
        "geometry" to "${from.lon - dLon},${from.lat - dLat},${from.lon + dLon},${from.lat + dLat}",
        "geometryType" to "esriGeometryEnvelope",
        "spatialRel" to "esriSpatialRelIntersects",
        "inSR" to "4326",
        "outFields" to SCHOOL_FIELDS
    )
}

private suspend fun query(url: String, vararg fields: Pair<String, String>): String = withContext(Dispatchers.IO) {
    val body = (fields.toList() + listOf("f" to "json", "returnGeometry" to "false"))
        .joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }
    // POST keeps the location out of the URL.
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.doOutput = true
        connection.outputStream.use { it.write(body.toByteArray()) }
        if (connection.responseCode != 200) throw IOException("School search returned ${connection.responseCode}")
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

fun parseNationalSchools(json: String): List<SchoolLocation> {
    try {
        val features = JSONObject(json).getJSONArray("features")
        return (0 until features.length()).mapNotNull { index ->
            val school = features.getJSONObject(index).getJSONObject("attributes")
            val low = grade(school.optString("GSLO")) ?: return@mapNotNull null
            val high = grade(school.optString("GSHI")) ?: return@mapNotNull null
            SchoolLocation(
                name = tidySchoolName(school.getString("SCH_NAME")),
                grades = low..high,
                point = GeoPoint(school.getDouble("LATCOD"), school.getDouble("LONCOD")),
                stats = SchoolStats(null, null, false, races(school)),
                state = school.getString("LSTATE").trim(),
                hasStateNumbers = false,
                id = school.optString("NCESSCH").trim(),
                districtId = school.optString("LEAID").trim(),
                // Negative means not reported.
                students = mapOf(1 to "G01", 7 to "G07", 10 to "G10")
                    .mapValues { school.optInt(it.value, -1) }.filterValues { it >= 0 }
            )
        }
    } catch (_: JSONException) {
        throw IOException("Unexpected answer from the school search")
    }
}

private fun grade(code: String): Int? = when (code) {
    "PK" -> -1
    "KG" -> 0
    else -> code.toIntOrNull()
}

private fun races(school: JSONObject): StudentRaces? {
    val counts = listOf("AS", "TR", "WH", "HI", "BL", "AM", "HP").map { school.optInt(it, -1) }
    val total = counts.sum()
    if (counts.any { it < 0 } || total == 0) return null
    val percents = counts.map { (it * 100.0 / total).roundToInt() }
    val (asian, mixed, white, hispanic, black) = percents
    return StudentRaces(asian, mixed, white, hispanic, black, percents[5], percents[6])
}

/** Some states list names like "OAK GROVE EL" or "OAK GROVE H S". */
fun tidySchoolName(name: String): String {
    val spaced = name.trim().replace(Regex("\\s+"), " ")
    if (spaced.any { it.isLowerCase() }) return spaced
    val endings = listOf(" EL" to " Elementary", " J H" to " Junior High", " JH" to " Junior High", " H S" to " High School", " HS" to " High School")
    val ending = endings.firstOrNull { spaced.endsWith(it.first) }
    val base = if (ending == null) spaced else spaced.removeSuffix(ending.first)
    return base.split(' ').joinToString(" ") { word ->
        // Leaves short codes such as PS alone.
        if (word.length <= 2 && word.none { it in "AEIOUY" }) word else word.lowercase().replaceFirstChar(Char::uppercase)
    } + ending?.second.orEmpty()
}
