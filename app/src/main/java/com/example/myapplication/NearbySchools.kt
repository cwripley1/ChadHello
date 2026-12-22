package com.example.myapplication

import java.net.URLEncoder

/** A public school from assets/school_locations.csv. Grade -1 is preschool and 0 is kindergarten. */
data class SchoolLocation(val name: String, val grades: IntRange, val point: GeoPoint) {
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
        val (low, high, lat, lon) = fields.takeLast(4)
        SchoolLocation(
            name = fields.dropLast(4).joinToString(","),
            grades = low.toInt()..high.toInt(),
            point = GeoPoint(lat.toDouble(), lon.toDouble())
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
