package com.example.myapplication

import java.text.Normalizer

/** The school a home is assigned to, or the nearest one where the zones don't cover it. */
data class HomeSchool(
    val level: String,
    val assigned: AssignedSchool?,
    val rating: Int?,
    val nearest: NearbySchool?,
    /** For the school shown: the assigned one, or else the nearest. */
    val stats: SchoolStats?
)

class SchoolFinder(
    private val zones: SchoolZones,
    private val ratings: Map<String, Int>,
    private val locations: List<SchoolLocation>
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
}

/** Zone and state names differ in accents, capitals and a final "School". */
fun matchingName(name: String): String =
    Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().removeSuffix(" school")
