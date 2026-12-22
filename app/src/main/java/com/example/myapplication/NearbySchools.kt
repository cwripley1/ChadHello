package com.example.myapplication

import java.net.URLEncoder

/** State numbers for 2024-25, in percent. Null means not reported, often to protect privacy at small schools. */
data class SchoolStats(val passingMath: Int?, val reducedLunch: Int?, val lunchIsEstimate: Boolean)

/** State average for all grades and schools, from the top of assets/school_locations.csv. */
const val STATE_PASSING_MATH = 33

/** A public school from assets/school_locations.csv. Grade -1 is preschool and 0 is kindergarten. */
data class SchoolLocation(val name: String, val grades: IntRange, val point: GeoPoint, val stats: SchoolStats) {
    val greatSchoolsUrl: String
        get() = "https://www.greatschools.org/search/search.page?q=" + URLEncoder.encode(name, "UTF-8") + "&state=AZ"
}

data class NearbySchool(val school: SchoolLocation, val distanceMeters: Double)

/** The nearest public school at each level, which isn't always the one a home is assigned to. */
data class NearestSchools(val elementary: NearbySchool?, val middle: NearbySchool?, val high: NearbySchool?)

fun parseSchoolLocations(csv: String): List<SchoolLocation> =
    csv.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
        // Read from the end, in case a name has a comma.
        val fields = line.split(',')
        val (low, high, lat, lon) = fields.takeLast(7)
        val (math, lunch, estimated) = fields.takeLast(3)
        SchoolLocation(
            name = fields.dropLast(7).joinToString(","),
            grades = low.toInt()..high.toInt(),
            point = GeoPoint(lat.toDouble(), lon.toDouble()),
            stats = SchoolStats(math.toIntOrNull(), lunch.toIntOrNull(), lunchIsEstimate = estimated == "1")
        )
    }

/** The area school_locations.csv covers, matching tools/build_school_locations.py. */
fun isInSchoolListArea(point: GeoPoint): Boolean = point.lat in 33.2..34.0 && point.lon in -112.5..-111.8

/** Goes by grades taught, not names: a K-8 school counts as both elementary and middle. */
fun nearestSchools(from: GeoPoint, schools: List<SchoolLocation>): NearestSchools {
    fun nearest(teaches: (IntRange) -> Boolean) = schools.filter { teaches(it.grades) }
        .map { NearbySchool(it, distanceMeters(from, it.point)) }
        .minByOrNull { it.distanceMeters }
    return NearestSchools(
        elementary = nearest { 1 in it },
        // Many high schools list grade 7 or 8 for students taking classes early.
        middle = nearest { 7 in it && it.last <= 9 },
        high = nearest { 10 in it }
    )
}

fun mathText(stats: SchoolStats?): String = "Math: " + (stats?.passingMath?.let { "$it% passing" } ?: "not reported")

fun lunchText(stats: SchoolStats?): String {
    val percent = stats?.reducedLunch ?: return "Free/reduced lunch: not reported"
    // The state reports nothing higher than "98% or more".
    return "Free/reduced lunch: $percent%" + (if (percent >= 98) " or more" else "") + if (stats.lunchIsEstimate) " (est.)" else ""
}
