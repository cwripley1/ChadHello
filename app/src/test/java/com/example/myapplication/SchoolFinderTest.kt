package com.example.myapplication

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
}
