package io.github.cwripley1.chadhello.homes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SchoolZonesTest {
    private val zones = SchoolZones.parse(File("src/main/assets/school_zones.txt").readText())

    /** Wherever the home-search skill is sure of a zone, the app must agree. Near a line, both must warn. */
    @Test
    fun matchesHomeSearchSkill() {
        val problems = javaClass.getResource("/school_zone_points.csv")!!.readText().trim().lines().drop(1).mapNotNull { line ->
            val f = line.split(',')
            val found = zones.schoolsAt(GeoPoint(f[0].toDouble(), f[1].toDouble())) ?: return@mapNotNull "$line -> nothing"
            fun agrees(school: AssignedSchool?, name: String, near: String) =
                school != null && if (near == "1") school.note != null else school.name == name
            val ok = agrees(found.elementary, f[2], f[3]) && agrees(found.middle, f[4], f[5])
            if (ok) null else "$line -> $found"
        }
        assertTrue("${problems.size} mismatches:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun findsSchoolsAwayFromBoundaries() {
        val schools = zones.schoolsAt(GeoPoint(33.300, -112.045))
        assertEquals(AssignedSchool("Kyrene de la Sierra"), schools?.elementary)
        assertEquals(AssignedSchool("Kyrene Altadeña Middle"), schools?.middle)
        assertEquals(AssignedSchool("Desert Vista High"), schools?.high)
    }

    private fun high(lat: Double, lon: Double) = highSchoolAt(GeoPoint(lat, lon))

    @Test
    fun highSchoolIsCertainAwayFromTheLine() {
        assertEquals(AssignedSchool("Mountain Pointe High"), high(33.3110, -111.9950)) // north of Chandler, east of Mountain
        assertEquals(AssignedSchool("Desert Vista High"), high(33.3090, -112.0080)) // north of Chandler, west of Mountain
        assertEquals(AssignedSchool("Desert Vista High"), high(33.3000, -111.9900)) // south of Chandler
        assertEquals(AssignedSchool("Mountain Pointe High"), high(33.3350, -111.9850)) // well north of Ray
        assertNull(high(33.3110, -111.9600)) // east of I-10
    }

    @Test
    fun highSchoolLineFollowsTheRoads() {
        assertEquals(AssignedSchool("Desert Vista High", "Close to Mountain Pkwy, where Mountain Pointe begins"), high(33.3090, -112.0025))
        assertEquals(AssignedSchool("Mountain Pointe High", "Close to Mountain Pkwy, where Desert Vista begins"), high(33.3105, -112.0028))
        assertEquals(AssignedSchool("Mountain Pointe High", "Close to Chandler Blvd, where Desert Vista begins"), high(33.3060, -111.9850))
        assertEquals("Mountain Pointe High", high(33.3146, -112.0050)?.name) // a straight diagonal gets this one wrong
    }

    @Test
    fun highSchoolIsVagueNorthOfRay() {
        assertEquals("Desert Vista High", high(33.3200, -112.0085)?.name)
        assertEquals("Mountain Pointe High", high(33.3200, -112.0050)?.name)
        assertTrue(high(33.3200, -112.0085)?.note.orEmpty().startsWith("Could be Mountain Pointe"))
    }

    @Test
    fun warnsNextToABoundary() = assertNotNull(zones.schoolsAt(GeoPoint(33.300, -112.0140))?.elementary?.note)

    @Test
    fun hasNothingInTheParkOrOutsideTheMap() {
        assertNull(zones.schoolsAt(GeoPoint(33.340, -112.060))) // South Mountain Park
        assertNull(zones.schoolsAt(GeoPoint(33.365, -112.130))) // north of the district
        assertNull(zones.schoolsAt(GeoPoint(33.448, -112.074))) // downtown Phoenix
        assertNull(zones.schoolsAt(GeoPoint(33.300, -111.800))) // east of the map
    }
}
