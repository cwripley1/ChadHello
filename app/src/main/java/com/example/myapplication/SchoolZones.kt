package com.example.myapplication

import kotlin.math.abs

/** A school and, when the home is close to another zone, a note saying so. */
data class AssignedSchool(val name: String, val note: String? = null)

data class Schools(val elementary: AssignedSchool, val middle: AssignedSchool?, val high: AssignedSchool?)

/** Kyrene and Tempe Union zones around Ahwatukee, from assets/school_zones.txt (2027-28). */
class SchoolZones private constructor(private val elementary: ZoneGrid, private val middle: ZoneGrid) {

    /** Null outside the Kyrene district or the area the map covers. */
    fun schoolsAt(point: GeoPoint): Schools? {
        val school = elementary.schoolAt(point) ?: return null
        return Schools(school, middle.schoolAt(point), highSchoolAt(point))
    }

    companion object {
        fun parse(text: String): SchoolZones {
            val layers = text.split(Regex("(?m)^layer ")).drop(1).associate { section ->
                section.substringBefore('\n').trim() to ZoneGrid.parse(section.lines().drop(1))
            }
            return SchoolZones(layers.getValue("elementary"), layers.getValue("middle"))
        }
    }
}

private const val OUTSIDE = '.'

private class ZoneGrid(
    private val origin: GeoPoint,
    private val latStep: Double,
    private val lonStep: Double,
    private val names: Map<Char, String>,
    private val rows: List<String>
) {
    fun schoolAt(point: GeoPoint): AssignedSchool? {
        val x = ((point.lon - origin.lon) / lonStep).toInt()
        val y = ((point.lat - origin.lat) / latStep).toInt()
        if (point.lon < origin.lon || point.lat > origin.lat) return null
        val cell = rows.getOrNull(y)?.getOrNull(x) ?: return null
        val nearby = countAround(x, y, WARNING_CELLS)
        // A lot on the edge of the park or district can land just past the line.
        val zone = if (cell in names) cell
        else countAround(x, y, HOME_CELLS).filterKeys { it in names }.maxByOrNull { it.value }?.key ?: return null
        val others = nearby.filter { (code, count) -> code != zone && code in names && count > 1 }
            .keys.map { names.getValue(it) }.sorted()
        val note = when {
            others.isNotEmpty() -> "Near the boundary with ${others.joinToString(" and ")}"
            (nearby[OUTSIDE] ?: 0) > 1 -> "Near the edge of the district"
            else -> null
        }
        return AssignedSchool(names.getValue(zone), note)
    }

    private fun countAround(x: Int, y: Int, reach: Int): Map<Char, Int> =
        (y - reach..y + reach).flatMap { row ->
            (x - reach..x + reach).mapNotNull { rows.getOrNull(row)?.getOrNull(it) }
        }.groupingBy { it }.eachCount()

    companion object {
        private const val HOME_CELLS = 4 // about 90 m
        private const val WARNING_CELLS = 7 // about 150 m, to cover the map's own error

        private val RUN = Regex("(\\d+)(\\D)")

        fun parse(lines: List<String>): ZoneGrid {
            fun pair(key: String) = lines.first { it.startsWith("$key ") }.split(' ').drop(1).map(String::toDouble)
            val (lat, lon) = pair("origin")
            val (latStep, lonStep) = pair("step")
            val names = lines.filter { it.startsWith("zone ") }.associate { it[5] to it.drop(7).trim() }
            val rows = lines.filter { it.firstOrNull()?.isDigit() == true }.map { line ->
                buildString {
                    for (run in RUN.findAll(line)) repeat(run.groupValues[1].toInt()) { append(run.groupValues[2]) }
                }
            }
            check(rows.size == lines.first { it.startsWith("rows ") }.drop(5).trim().toInt()) { "Incomplete school zones" }
            return ZoneGrid(GeoPoint(lat, lon), latStep, lonStep, names, rows)
        }
    }
}

// Desert Vista / Mountain Pointe, traced from Tempe Union's attendance map (2021):
// https://www.tempeunion.org/about-tuhsd/enrollment/attendance-boundaries
// That map is coarse, so anything within about half a mile of the line gets a note.
private const val CHANDLER_BLVD = 33.3053
private const val RAY_RD = 33.3200
private const val NORTH_OF_RAY = 33.3245
private const val I_10 = -111.9718
private const val SEVENTH_AVE = -112.0830
private const val TWENTY_FOURTH_ST = -112.0320
private const val HALF_MILE_LAT = 0.0072
private const val HALF_MILE_LON = 0.0085

/** Longitude of the Mountain Pkwy line at a latitude. */
private fun mountainPkwy(lat: Double): Double {
    val t = (lat - CHANDLER_BLVD) / (33.3210 - CHANDLER_BLVD)
    return -111.9975 + t * (-112.0064 - -111.9975)
}

/** Null east of I-10, which this line doesn't cover. */
fun highSchoolAt(point: GeoPoint): AssignedSchool? {
    val (lat, lon) = point
    if (lon >= I_10) return null
    val inDesertVista: Boolean
    val near: Boolean
    if (lon < SEVENTH_AVE) {
        inDesertVista = true
        near = false
    } else if (lat < CHANDLER_BLVD) {
        inDesertVista = true
        near = lon >= I_10 - HALF_MILE_LON ||
            (lat > CHANDLER_BLVD - HALF_MILE_LAT && lon > mountainPkwy(CHANDLER_BLVD) - HALF_MILE_LON)
    } else {
        val northEdge = if (lon < TWENTY_FOURTH_ST) RAY_RD else NORTH_OF_RAY
        val eastEdge = mountainPkwy(minOf(lat, 33.3210))
        inDesertVista = lat < northEdge && lon < eastEdge
        near = (abs(lat - northEdge) < HALF_MILE_LAT && lon < eastEdge + HALF_MILE_LON) ||
            (abs(lon - eastEdge) < HALF_MILE_LON && lat < northEdge + HALF_MILE_LAT) ||
            (lat - CHANDLER_BLVD < HALF_MILE_LAT && lon > eastEdge - HALF_MILE_LON)
    }
    return AssignedSchool(
        if (inDesertVista) "Desert Vista High" else "Mountain Pointe High",
        if (near) "Near the ${if (inDesertVista) "Mountain Pointe" else "Desert Vista"} line, so confirm this one" else null
    )
}
