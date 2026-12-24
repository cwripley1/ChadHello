package io.github.cwripley1.chadhello.homes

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
    fun readsNamesWithCommasAndMakesLinks() {
        val school = parseSchoolLocations("# note\nArts, Music & More,-1,8,33.5,-112.0,,98,1,14/8/52/20/5/1/0\n").single()
        assertEquals("Arts, Music & More", school.name)
        assertEquals(SchoolStats(null, 98, true, StudentRaces(14, 8, 52, 20, 5, 1, 0)), school.stats)
        assertEquals(
            "https://www.greatschools.org/search/search.page?lat=33.5&lon=-112.0&distance=5&gradeLevels=m&sort=distance&st=public&state=AZ",
            school.greatSchoolsUrl("Middle")
        )
    }

    @Test
    fun statsArePlausibleAndMostlyPresent() {
        val stats = schools.map { it.stats }
        assertTrue(stats.count { it.passingMath != null } > 500)
        assertTrue(stats.count { it.reducedLunch != null } > 500)
        assertTrue(stats.all { (it.passingMath ?: 50) in 1..100 && (it.reducedLunch ?: 50) in 1..98 })
        val header = File("src/main/assets/school_locations.csv").readLines().first { "State average" in it }
        assertEquals("# State average passing math: $STATE_PASSING_MATH%", header)
    }

    @Test
    fun describesStats() {
        assertEquals("Math: 70% passing", mathText(SchoolStats(70, 18, false, null)))
        assertEquals("Free/reduced lunch: 18%", lunchText(SchoolStats(70, 18, false, null)))
        assertEquals("Free/reduced lunch: 98% or more (est.)", lunchText(SchoolStats(70, 98, true, null)))
        assertEquals("Math: not reported", mathText(null))
        assertEquals("Free/reduced lunch: not reported", lunchText(null))
    }

    @Test
    fun describesRaces() {
        fun text(races: StudentRaces?) = racesText(SchoolStats(null, null, false, races))
        assertEquals(
            "Students: Asian 14%, mixed race 8%, White 52%, Hispanic 20%, Black 5%, Native American 1%",
            text(StudentRaces(14, 8, 52, 20, 5, 1, 0))
        )
        assertEquals(
            "Students: Asian 0%, mixed race 0%, White 0%, Hispanic 100%, Black 0%",
            text(StudentRaces(0, 0, 0, 100, 0, 0, 0))
        )
        assertEquals("Students: not reported", text(null))
    }

    @Test
    fun racesAddUpToAboutAHundred() {
        val races = schools.mapNotNull { it.stats.races }
        assertTrue(races.size > 500)
        assertTrue(races.all { it.asian + it.mixed + it.white + it.hispanic + it.black + it.nativeAmerican + it.pacificIslander in 97..103 })
    }
}
