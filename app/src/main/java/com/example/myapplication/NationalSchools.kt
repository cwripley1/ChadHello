package com.example.myapplication

import kotlinx.coroutines.Dispatchers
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
private const val OPEN_NEIGHBORHOOD_SCHOOLS =
    "CHARTER_TEXT<>'Yes' AND SCHOOL_TYPE_TEXT='Regular School' AND VIRTUAL<>'Full Virtual' AND " +
        "SY_STATUS_TEXT NOT IN ('Closed','Inactive','Future') AND GSLO NOT IN ('M','N') AND GSHI NOT IN ('PK','KG')"
private const val METERS_PER_MILE = 1609.344

/** Schools for a home anywhere in the US: ours in the Phoenix area, or else the nearest from the live search. */
suspend fun SchoolFinder.schoolsAnywhere(point: GeoPoint): List<HomeSchool> {
    schoolsFor(point).let { if (it.isNotEmpty()) return it }
    val nearest = try {
        nearestSchoolsLive(point)
    } catch (_: IOException) {
        return emptyList()
    }
    val levels = listOf("Elementary" to nearest.elementary, "Middle" to nearest.middle, "High" to nearest.high)
    if (levels.all { (_, school) -> school == null }) return emptyList()
    return levels.map { (level, school) -> HomeSchool(level, null, null, school, school?.school?.stats) }
}

/** Starts close to home and widens until it finds every level. Finds what it can within about 40 miles. */
private suspend fun nearestSchoolsLive(from: GeoPoint): NearestSchools = withContext(Dispatchers.IO) {
    var nearest = NearestSchools(null, null, null)
    for (miles in listOf(3, 10, 40)) {
        nearest = nearestSchools(from, parseNationalSchools(querySchools(from, miles)))
        // The search area is a box, so a school past its edge could be closer than one found in a corner.
        val farthest = listOf(nearest.elementary, nearest.middle, nearest.high)
            .maxOf { it?.distanceMeters ?: Double.MAX_VALUE }
        if (farthest <= miles * METERS_PER_MILE) break
    }
    nearest
}

private fun querySchools(from: GeoPoint, miles: Int): String {
    val dLat = miles * METERS_PER_MILE / METERS_PER_DEGREE
    val dLon = dLat / cos(Math.toRadians(from.lat))
    val body = mapOf(
        "f" to "json",
        "where" to OPEN_NEIGHBORHOOD_SCHOOLS,
        "geometry" to "${from.lon - dLon},${from.lat - dLat},${from.lon + dLon},${from.lat + dLat}",
        "geometryType" to "esriGeometryEnvelope",
        "spatialRel" to "esriSpatialRelIntersects",
        "inSR" to "4326",
        "outFields" to "SCH_NAME,LSTATE,GSLO,GSHI,LATCOD,LONCOD,AS,TR,WH,HI,BL,AM,HP",
        "returnGeometry" to "false"
    ).entries.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }

    // POST keeps the location out of the URL.
    val connection = URL(SCHOOLS_URL).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.doOutput = true
        connection.outputStream.use { it.write(body.toByteArray()) }
        if (connection.responseCode != 200) throw IOException("School search returned ${connection.responseCode}")
        return connection.inputStream.bufferedReader().use { it.readText() }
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
                hasStateNumbers = false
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
