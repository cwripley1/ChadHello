package io.github.cwripley1.chadhello.homes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SchoolFinderTest {
    private fun asset(name: String) = File("src/main/assets/$name").readText()
    private val finder = SchoolFinder(
        SchoolZones.parse(asset("school_zones.txt")),
        parseRatings(asset("school_ratings.csv")),
        parseSchoolLocations(asset("school_locations.csv"))
    )

    @Test
    fun usesAssignedSchoolsInsideTheZones() {
        val schools = finder.schoolsFor(GeoPoint(33.300, -112.045))
        assertEquals(listOf("Elementary", "Middle", "High"), schools.map { it.level })
        assertEquals("Kyrene de la Sierra", schools[0].assigned?.name)
        assertEquals(10, schools[0].rating)
    }

    @Test
    fun usesNearestSchoolsElsewhereInPhoenix() {
        val schools = finder.schoolsFor(GeoPoint(33.448, -112.074))
        assertEquals(3, schools.size)
        schools.forEach {
            assertNull(it.assigned)
            assertNotNull(it.nearest)
        }
    }

    @Test
    fun showsNoSchoolsFarFromPhoenix() = assertTrue(finder.schoolsFor(GeoPoint(32.78, -96.80)).isEmpty()) // Dallas

    @Test
    fun everyZonedSchoolHasStats() {
        val byName = parseSchoolLocations(asset("school_locations.csv")).groupBy { matchingName(it.name) }
        val problems = parseRatings(asset("school_ratings.csv")).keys.filter {
            val matches = byName[matchingName(it)].orEmpty()
            matches.size != 1 || matches[0].stats.passingMath == null || matches[0].stats.reducedLunch == null || matches[0].stats.races == null
        }
        assertTrue("No single match with stats: $problems", problems.isEmpty())
    }

    @Test
    fun showsStatsForTheSchoolOnTheCard() {
        val sierra = finder.schoolsFor(GeoPoint(33.300, -112.045))[0].stats
        assertEquals(67, sierra?.passingMath)
        assertEquals(23, sierra?.reducedLunch)
        assertNotNull(sierra?.races)
        val nearest = finder.schoolsFor(GeoPoint(33.448, -112.074))[0]
        assertEquals(nearest.nearest?.school?.stats, nearest.stats)
    }
}
