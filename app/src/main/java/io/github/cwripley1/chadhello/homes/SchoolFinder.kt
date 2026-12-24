package io.github.cwripley1.chadhello.homes

import java.text.Normalizer

/** The school a home is assigned to, or the nearest one where the zones don't cover it. */
data class HomeSchool(
    val level: String,
    val assigned: AssignedSchool?,
    val rating: Int?,
    val nearest: NearbySchool?,
    /** For the school shown: the assigned one, or else the nearest. */
    val stats: SchoolStats?,
    /** The home's own district at this level, or null if it wasn't looked up. */
    val district: String? = null,
    val reach: Reach = Reach.ANY_DISTRICT
)

/** How [HomeSchool.nearest] was chosen. */
enum class Reach { ONLY_IN_DISTRICT, HOME_DISTRICT, ANY_DISTRICT }

class SchoolFinder(
    private val zones: SchoolZones,
    private val ratings: Map<String, Int>,
    private val locations: List<SchoolLocation>,
    /** By federal school ID. */
    private val stateNumbers: Map<String, SchoolStats> = emptyMap()
) {
    private val statsByName = locations.associate { matchingName(it.name) to it.stats }

    /** One entry per level, or an empty list outside the area the app covers. */
    fun schoolsFor(point: GeoPoint): List<HomeSchool> {
        val zoned = zones.schoolsAt(point)
        val nearest = if (isInSchoolListArea(point)) nearestSchools(point, locations) else null
        if (zoned == null && nearest == null) return emptyList()
        fun school(level: String, assigned: AssignedSchool?, nearby: NearbySchool?) =
            HomeSchool(
                level, assigned, ratings[assigned?.name], nearby,
                stats = if (assigned != null) statsByName[matchingName(assigned.name)] else nearby?.school?.stats
            )
        return listOf(
            school("Elementary", zoned?.elementary, nearest?.elementary),
            school("Middle", zoned?.middle, nearest?.middle),
            school("High", zoned?.high, nearest?.high)
        )
    }

    /**
     * Prefers an assigned school, then one in the home's own district from [live], then [offline]'s nearest. Adds math
     * and lunch numbers to live results in Arizona.
     */
    fun combine(offline: List<HomeSchool>, live: List<HomeSchool>): List<HomeSchool> {
        val found = live.map(::withStateNumbers)
        if (offline.isEmpty()) return found
        return offline.zip(found) { ours, theirs ->
            when {
                ours.assigned != null -> ours
                theirs.nearest == null -> ours.copy(district = theirs.district)
                else -> theirs
            }
        }
    }

    private fun withStateNumbers(found: HomeSchool): HomeSchool {
        val nearest = found.nearest ?: return found
        val school = nearest.school
        if (school.state != "AZ") return found
        val numbers = stateNumbers[school.id]
        val stats = SchoolStats(
            numbers?.passingMath, numbers?.reducedLunch, numbers?.lunchIsEstimate == true, school.stats.races
        )
        return found.copy(nearest = nearest.copy(school = school.copy(stats = stats, hasStateNumbers = true)), stats = stats)
    }
}

/** Zone and state names differ in accents, capitals and a final "School". */
fun matchingName(name: String): String =
    Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().removeSuffix(" school")

/** Says how sure the app is about a school it isn't certain a home is assigned to. */
fun nearestNote(level: String, reach: Reach, distance: String): String = when (reach) {
    Reach.ONLY_IN_DISTRICT -> "Only ${level.lowercase()} school in the district ($distance)"
    Reach.HOME_DISTRICT -> "Nearest in the district ($distance), may not be the assigned school"
    Reach.ANY_DISTRICT -> "Nearest ($distance), may be in another district"
}

/** The home's district, or each level's where they differ. Null if none was looked up. */
fun districtText(schools: List<HomeSchool>): String? {
    val levels = schools.filter { it.district != null }.groupBy({ it.district }, { it.level.lowercase() })
    if (levels.isEmpty()) return null
    if (levels.size == 1) return "District: ${levels.keys.single()}"
    return "Districts: " + levels.entries.joinToString("; ") { (name, taught) -> "$name (${taught.joinToString(" and ")})" }
}
