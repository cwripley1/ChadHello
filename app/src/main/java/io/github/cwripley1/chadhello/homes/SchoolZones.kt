package io.github.cwripley1.chadhello.homes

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

// Desert Vista / Mountain Pointe, from Tempe Union's attendance map (2021):
// https://www.tempeunion.org/about-tuhsd/enrollment/attendance-boundaries
// South of Ray Rd the line follows two real roads, placed here from OpenStreetMap.
// North of Ray the map shows only a rough diagonal to the preserve near 32nd St.
private const val I_10 = -111.9718
private const val RAY_RD = 33.3153

private val CHANDLER_BLVD = listOf(GeoPoint(33.3052, I_10), GeoPoint(33.3052, -111.9973))
private val MOUNTAIN_PKWY = listOf(
    GeoPoint(33.3052, -111.9973), GeoPoint(33.3062, -111.9974), GeoPoint(33.3069, -111.9977),
    GeoPoint(33.3074, -111.9981), GeoPoint(33.3078, -111.9986), GeoPoint(33.3081, -111.9993),
    GeoPoint(33.3084, -112.0003), GeoPoint(33.3088, -112.0012), GeoPoint(33.3092, -112.0019),
    GeoPoint(33.3097, -112.0026), GeoPoint(33.3103, -112.0034), GeoPoint(33.3113, -112.0048),
    GeoPoint(33.3119, -112.0054), GeoPoint(33.3129, -112.0061), GeoPoint(33.3138, -112.0066),
    GeoPoint(33.3146, -112.0068), GeoPoint(RAY_RD, -112.0068)
)
private val NORTH_OF_RAY = listOf(
    GeoPoint(RAY_RD, -112.0068), GeoPoint(33.3200, -112.0068),
    GeoPoint(33.3228, -112.0091), GeoPoint(33.3268, -112.0139)
)

/** Everything on the Desert Vista side; the west and south edges are just far outside Ahwatukee. */
private val DESERT_VISTA = CHANDLER_BLVD + MOUNTAIN_PKWY + NORTH_OF_RAY +
    GeoPoint(33.3268, -112.2) + GeoPoint(33.2, -112.2) + GeoPoint(33.2, I_10) + CHANDLER_BLVD.first()

private const val ROAD_WARNING_METERS = 150.0 // about 500 ft
private const val DIAGONAL_WARNING_METERS = 800.0 // about half a mile

/** Null east of I-10, which this line doesn't cover. */
fun highSchoolAt(point: GeoPoint): AssignedSchool? {
    if (point.lon >= I_10) return null
    val inDesertVista = isInside(point, listOf(DESERT_VISTA))
    val other = if (inDesertVista) "Mountain Pointe" else "Desert Vista"
    val (road, distance) = listOf("Chandler Blvd" to CHANDLER_BLVD, "Mountain Pkwy" to MOUNTAIN_PKWY)
        .map { (name, line) -> name to distanceToLineMeters(point, line) }
        .minBy { it.second }
    val note = when {
        point.lat > RAY_RD && distanceToLineMeters(point, NORTH_OF_RAY) < DIAGONAL_WARNING_METERS ->
            "Could be $other: the district's map is vague here, so confirm with Tempe Union"
        distance < ROAD_WARNING_METERS -> "Close to $road, where $other begins"
        else -> null
    }
    return AssignedSchool(if (inDesertVista) "Desert Vista High" else "Mountain Pointe High", note)
}
