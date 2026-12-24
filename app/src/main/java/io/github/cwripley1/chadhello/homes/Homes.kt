package io.github.cwripley1.chadhello.homes

import org.json.JSONObject
import java.io.IOException
import kotlin.math.cos
import kotlin.math.hypot

data class GeoPoint(val lat: Double, val lon: Double)

data class Home(
    val street: String,
    val city: String,
    val zip: String,
    val apn: String,
    /** Distance to the edge of the lot; 0 when standing on it. */
    val distanceMeters: Double,
    /** Middle of the lot. */
    val center: GeoPoint
) {
    val zillowUrl: String
        get() = "https://www.zillow.com/homes/" + "$street, $city, AZ $zip".replace(' ', '-') + "_rb/"

    val countyUrl: String
        get() = "https://maps.mcassessor.maricopa.gov/?esearch=${apn.filter(Char::isLetterOrDigit)}&slayer=0&exprnum=0"
}

const val METERS_PER_DEGREE = 111_320.0

/** Parses an ArcGIS parcel query response into homes, nearest first. */
fun parseHomes(json: String, from: GeoPoint): List<Home> {
    val root = JSONObject(json)
    root.optJSONObject("error")?.let { throw IOException("Parcel map error: ${it.optString("message")}") }
    val features = root.getJSONArray("features")
    return (0 until features.length()).mapNotNull { i ->
        val feature = features.getJSONObject(i)
        val attributes = feature.getJSONObject("attributes")
        // Formatted like "2535 E TAXIDEA WAY   PHOENIX  85048"
        val parts = attributes.optString("ADDRESS").trim().split(Regex("\\s{2,}"))
        val rings = feature.optJSONObject("geometry")?.optJSONArray("rings")
        if (parts.size != 3 || rings == null) return@mapNotNull null
        val lot = (0 until rings.length()).map { r ->
            val ring = rings.getJSONArray(r)
            (0 until ring.length()).map { p ->
                val point = ring.getJSONArray(p)
                GeoPoint(lat = point.getDouble(1), lon = point.getDouble(0))
            }
        }
        Home(
            street = parts[0].toTitleCase(),
            city = parts[1].toTitleCase(),
            zip = parts[2],
            apn = attributes.optString("APN"),
            distanceMeters = distanceToLotMeters(from, lot),
            center = centerOf(lot.flatten())
        )
    }.sortedBy { it.distanceMeters }
}

private fun centerOf(points: List<GeoPoint>) = GeoPoint(
    lat = (points.minOf { it.lat } + points.maxOf { it.lat }) / 2,
    lon = (points.minOf { it.lon } + points.maxOf { it.lon }) / 2
)

/** Distance from a point to a lot outline, or 0 if the point is inside it. */
fun distanceToLotMeters(from: GeoPoint, rings: List<List<GeoPoint>>): Double =
    if (isInside(from, rings)) 0.0 else rings.minOf { distanceToLineMeters(from, it) }

/** Whether a point is inside an area, given as closed rings (first point repeated at the end). */
fun isInside(point: GeoPoint, rings: List<List<GeoPoint>>): Boolean =
    rings.sumOf { ring ->
        ring.zipWithNext().count { (a, b) ->
            (a.lat > point.lat) != (b.lat > point.lat) &&
                a.lon + (b.lon - a.lon) * (point.lat - a.lat) / (b.lat - a.lat) > point.lon
        }
    } % 2 == 1

fun distanceMeters(from: GeoPoint, to: GeoPoint): Double = distanceToLineMeters(from, listOf(to, to))

/** Distance from a point to the nearest part of a line. */
fun distanceToLineMeters(from: GeoPoint, line: List<GeoPoint>): Double {
    // Flat x/y meters centered on the point: accurate enough within a few miles.
    val lonScale = METERS_PER_DEGREE * cos(Math.toRadians(from.lat))
    return line.zipWithNext().minOf { (a, b) ->
        val ax = (a.lon - from.lon) * lonScale
        val ay = (a.lat - from.lat) * METERS_PER_DEGREE
        val bx = (b.lon - from.lon) * lonScale
        val by = (b.lat - from.lat) * METERS_PER_DEGREE
        val lengthSquared = (bx - ax) * (bx - ax) + (by - ay) * (by - ay)
        val t = if (lengthSquared == 0.0) 0.0
        else (-(ax * (bx - ax) + ay * (by - ay)) / lengthSquared).coerceIn(0.0, 1.0)
        hypot(ax + t * (bx - ax), ay + t * (by - ay))
    }
}

private fun String.toTitleCase() =
    lowercase().split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
