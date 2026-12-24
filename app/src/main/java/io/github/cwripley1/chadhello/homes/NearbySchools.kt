package io.github.cwripley1.chadhello.homes

/** Percent of students by race; rounding can make the total slightly off 100. */
data class StudentRaces(
    val asian: Int,
    val mixed: Int,
    val white: Int,
    val hispanic: Int,
    val black: Int,
    val nativeAmerican: Int,
    val pacificIslander: Int
)

/** Numbers for 2024-25, in percent. Null means not reported, often to protect privacy at small schools. */
data class SchoolStats(val passingMath: Int?, val reducedLunch: Int?, val lunchIsEstimate: Boolean, val races: StudentRaces?)

/** State average for all grades and schools, from the top of assets/school_locations.csv. */
const val STATE_PASSING_MATH = 33

/**
 * A public school. Grade -1 is preschool and 0 is kindergarten. [hasStateNumbers] is false outside Arizona, where the
 * app has no math or lunch numbers.
 */
data class SchoolLocation(
    val name: String,
    val grades: IntRange,
    val point: GeoPoint,
    val stats: SchoolStats,
    val state: String = "AZ",
    val hasStateNumbers: Boolean = true,
    /** Blank in the offline list, which doesn't have it. */
    val districtId: String = "",
    /** Students in grades 1, 7 and 10, which stand for the three levels. Leaves out any not reported. */
    val students: Map<Int, Int> = emptyMap(),
    /** The federal school ID. Blank in the offline list, which doesn't have it. */
    val id: String = ""
) {
    /**
     * GreatSchools' list of public schools at one [level], nearest to this school first, so this one is at or near
     * the top. Searching by name often misses, because names repeat and are abbreviated differently.
     */
    fun greatSchoolsUrl(level: String): String =
        "https://www.greatschools.org/search/search.page?lat=${point.lat}&lon=${point.lon}&distance=5" +
            "&gradeLevels=${level.take(1).lowercase()}&sort=distance&st=public&state=$state"
}

data class NearbySchool(val school: SchoolLocation, val distanceMeters: Double)

/** The nearest public school at each level, which isn't always the one a home is assigned to. */
data class NearestSchools(val elementary: NearbySchool?, val middle: NearbySchool?, val high: NearbySchool?)

fun parseSchoolLocations(csv: String): List<SchoolLocation> =
    csv.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
        // Read from the end, in case a name has a comma.
        val fields = line.split(',')
        val (low, high, lat, lon) = fields.takeLast(8)
        val (math, lunch, estimated, races) = fields.takeLast(4)
        SchoolLocation(
            name = fields.dropLast(8).joinToString(","),
            grades = low.toInt()..high.toInt(),
            point = GeoPoint(lat.toDouble(), lon.toDouble()),
            stats = SchoolStats(math.toIntOrNull(), lunch.toIntOrNull(), estimated == "1", parseRaces(races))
        )
    }

/** Math and lunch numbers for Arizona schools by federal ID, from arizona_schools.csv. They don't include race. */
fun parseStateNumbers(csv: String): Map<String, SchoolStats> =
    csv.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.associate { line ->
        val (id, math, lunch, estimated) = line.split(',')
        id to SchoolStats(math.toIntOrNull(), lunch.toIntOrNull(), estimated == "1", null)
    }

/** The area school_locations.csv covers, matching tools/build_school_locations.py. */
fun isInSchoolListArea(point: GeoPoint): Boolean = point.lat in 33.2..34.0 && point.lon in -112.5..-111.8

private fun parseRaces(field: String): StudentRaces? {
    if (field.isEmpty()) return null
    val percents = field.split('/').map(String::toInt)
    val (asian, mixed, white, hispanic, black) = percents
    return StudentRaces(asian, mixed, white, hispanic, black, percents[5], percents[6])
}

/**
 * Leaves out small specialty programs, which the federal data often calls regular schools: any with under a tenth as many
 * students in [grade] as the largest in the same district. Comparing within the district keeps small rural schools.
 */
fun mainSchools(schools: List<SchoolLocation>, grade: Int): List<SchoolLocation> =
    schools.groupBy { it.districtId }.values.flatMap { district ->
        val largest = district.maxOf { it.students[grade] ?: 0 }
        district.filter { school -> school.students[grade]?.let { it * 10 >= largest } ?: true }
    }

/** Goes by grades taught, not names: a K-8 school counts as both elementary and middle. */
fun nearestSchools(from: GeoPoint, schools: List<SchoolLocation>): NearestSchools {
    fun nearest(grade: Int, teaches: (IntRange) -> Boolean) = mainSchools(schools.filter { teaches(it.grades) }, grade)
        .map { NearbySchool(it, distanceMeters(from, it.point)) }
        .minByOrNull { it.distanceMeters }
    return NearestSchools(
        elementary = nearest(1) { 1 in it },
        // Many high schools list grade 7 or 8 for students taking classes early.
        middle = nearest(7) { 7 in it && it.last <= 9 },
        high = nearest(10) { 10 in it }
    )
}

fun mathText(stats: SchoolStats?): String = "Math: " + (stats?.passingMath?.let { "$it% passing" } ?: "not reported")

fun lunchText(stats: SchoolStats?): String {
    val percent = stats?.reducedLunch ?: return "Free/reduced lunch: not reported"
    // The state reports nothing higher than "98% or more".
    return "Free/reduced lunch: $percent%" + (if (percent >= 98) " or more" else "") + if (stats.lunchIsEstimate) " (est.)" else ""
}

/** The first five always show, in a fixed order that makes schools easy to compare. */
fun racesText(stats: SchoolStats?): String {
    val races = stats?.races ?: return "Students: not reported"
    val always = listOf(
        "Asian" to races.asian, "mixed race" to races.mixed, "White" to races.white,
        "Hispanic" to races.hispanic, "Black" to races.black
    )
    val ifAny = listOf("Native American" to races.nativeAmerican, "Pacific Islander" to races.pacificIslander)
        .filter { it.second > 0 }
    return "Students: " + (always + ifAny).joinToString(", ") { (label, percent) -> "$label $percent%" }
}
