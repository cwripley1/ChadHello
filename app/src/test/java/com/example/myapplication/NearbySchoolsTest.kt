package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NearbySchoolsTest {
    private val schools = parseSchoolLocations(File("src/main/assets/school_locations.csv").readText())

    private fun namesNear(lat: Double, lon: Double) = nearestSchools(GeoPoint(lat, lon), schools)
        .let { listOf(it.elementary?.school?.name, it.middle?.school?.name, it.high?.school?.name) }

    @Test
    fun everySchoolIsValid() {
        assertEquals(562, schools.size)
        val bad = schools.filter {
            it.name.isBlank() || it.grades.isEmpty() || it.grades.first < -1 || it.grades.last !in 1..12 ||
                it.point.lat !in 33.2..34.0 || it.point.lon !in -112.5..-111.8
        }
        assertTrue("Bad rows: $bad", bad.isEmpty())
    }

    @Test
    fun findsNearestOutsideTheZones() {
        // Downtown Phoenix, where one K-8 school covers two levels
        assertEquals(
            listOf("Kenilworth Elementary School", "Kenilworth Elementary School", "Franklin Police and Fire High School"),
            namesNear(33.4640, -112.0850)
        )
        // Laveen
        assertEquals("Betty Fairfax High School", namesNear(33.3700, -112.1800)[2])
    }

    @Test
    fun highSchoolListingGradeSevenIsNotAMiddleSchool() {
        val high = schools.first { it.name == "North Canyon High School" }
        assertEquals(7..12, high.grades)
        val near = nearestSchools(high.point, schools)
        assertEquals(high, near.high?.school)
        assertEquals(0.0, near.high!!.distanceMeters, 0.01)
        assertTrue(near.middle!!.school.grades.last <= 9)
    }

    @Test
    fun levelIsNullWithoutASchool() = assertNull(nearestSchools(GeoPoint(33.4, -112.0), emptyList()).high)

    @Test
    fun readsNamesWithCommasAndEncodesLinks() {
        val school = parseSchoolLocations("# note\nArts, Music & More,-1,8,33.5,-112.0\n").single()
        assertEquals("Arts, Music & More", school.name)
        assertEquals(
            "https://www.greatschools.org/search/search.page?q=Arts%2C+Music+%26+More&state=AZ",
            school.greatSchoolsUrl
        )
    }
}
