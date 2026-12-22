package com.example.myapplication

/** The school a home is assigned to, or the nearest one where the zones don't cover it. */
data class HomeSchool(
    val level: String,
    val assigned: AssignedSchool?,
    val rating: Int?,
    val nearest: NearbySchool?
)

class SchoolFinder(
    private val zones: SchoolZones,
    private val ratings: Map<String, Int>,
    private val locations: List<SchoolLocation>
) {
    /** One entry per level, or an empty list outside the area the app covers. */
    fun schoolsFor(point: GeoPoint): List<HomeSchool> {
        val zoned = zones.schoolsAt(point)
        val nearest = if (isInSchoolListArea(point)) nearestSchools(point, locations) else null
        if (zoned == null && nearest == null) return emptyList()
        fun school(level: String, assigned: AssignedSchool?, nearby: NearbySchool?) =
            HomeSchool(level, assigned, ratings[assigned?.name], nearby)
        return listOf(
            school("Elementary", zoned?.elementary, nearest?.elementary),
            school("Middle", zoned?.middle, nearest?.middle),
            school("High", zoned?.high, nearest?.high)
        )
    }
}
