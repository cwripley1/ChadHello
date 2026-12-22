package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.io.IOException

class SchoolDistrictTest {
    private val home = GeoPoint(40.0, -100.0)
    private val whole = SchoolDistrict("1000001", "Oak ISD", -1..12)
    private val stats = SchoolStats(null, null, false, null)
    private fun school(name: String, grades: IntRange, away: Double, district: String = whole.id) =
        SchoolLocation(name, grades, GeoPoint(home.lat + away, home.lon), stats, "TX", false, district)

    private fun district(id: String, name: String, low: String, high: String) =
        """{"attributes":{"GEOID":"$id","NAME":"$name","LOGRADE":"$low","HIGRADE":"$high"}}"""

    @Test
    fun readsDistricts() {
        val json = """{"features":[${district("1000001", "Oak Independent School District", "PK", "12")},
            ${district("1' OR 1", "Bad ID", "PK", "12")},${district("1000002", "Elm High", "09", "12")}]}"""
        assertEquals(listOf(whole, SchoolDistrict("1000002", "Elm High", 9..12)), parseDistricts(json))
        assertThrows(IOException::class.java) { parseDistricts("""{"error":{"code":404}}""") }
    }

    @Test
    fun staysInTheHomesDistrict() {
        val schools = listOf(
            school("Closer", -1..5, 0.01, "1000009"), school("Ours", -1..5, 0.02), school("Ours Too", -1..5, 0.03),
            school("Our High", 9..12, 0.05)
        )
        val (elementary, middle, high) = districtSchools(home, listOf(whole), schools)
        assertEquals("Ours", elementary.nearest?.school?.name)
        assertEquals(Reach.HOME_DISTRICT, elementary.reach)
        assertNull(middle.nearest)
        assertEquals("Our High", high.nearest?.school?.name)
        assertEquals(Reach.ONLY_IN_DISTRICT, high.reach)
    }

    @Test
    fun matchesSplitDistrictsByGrade() {
        val split = listOf(SchoolDistrict("1000002", "High District", 9..12), SchoolDistrict("1000003", "Lower District", -1..8))
        val schools = listOf(school("Lower", 0..8, 0.01, "1000003"), school("Upper", 9..12, 0.01, "1000002"))
        val found = districtSchools(home, split, schools)
        assertEquals(listOf("Lower", "Lower", "Upper"), found.map { it.nearest?.school?.name })
        assertEquals("Districts: Lower District (elementary and middle); High District (high)", districtText(found))
    }

    @Test
    fun usesACombinedHighSchoolOnlyWhenThereIsNoMiddleSchool() {
        val combined = school("Combined", 7..12, 0.01)
        assertEquals("Combined", districtSchools(home, listOf(whole), listOf(combined))[1].nearest?.school?.name)
        val both = districtSchools(home, listOf(whole), listOf(combined, school("Middle", 6..8, 0.02)))[1]
        assertEquals("Middle", both.nearest?.school?.name)
        assertEquals(Reach.HOME_DISTRICT, both.reach)
    }

    @Test
    fun keepsTheDistrictNameWhenItsIdMatchesNoSchools() {
        val found = districtSchools(home, listOf(whole), listOf(school("Other", -1..5, 0.01, "1000009")))
        assertEquals(List(3) { null }, found.map { it.nearest })
        assertEquals("District: Oak ISD", districtText(found))
        assertNull(districtText(found.map { it.copy(district = null) }))
    }

    @Test
    fun combinesWithTheOfflineList() {
        val listed = school("Oak School", -1..5, 0.02).copy(stats = SchoolStats(50, 40, false, null), hasStateNumbers = true, districtId = "")
        val finder = SchoolFinder(SchoolZones.parse(File("src/main/assets/school_zones.txt").readText()), emptyMap(), listOf(listed))
        val live = districtSchools(home, listOf(whole), listOf(school("Oak", -1..5, 0.02)))
        val wrong = NearbySchool(school("Closer", 0..12, 0.01), 1.0)
        val offline = listOf("Elementary", "Middle", "High").map { HomeSchool(it, null, null, wrong, stats) }
        val zoned = offline.mapIndexed { index, it -> if (index == 2) it.copy(assigned = AssignedSchool("Zoned", null)) else it }
        val (elementary, middle, high) = finder.combine(zoned, live)
        assertEquals(50, elementary.stats?.passingMath)
        assertEquals("Oak School", elementary.nearest?.school?.name)
        assertEquals("Closer", middle.nearest?.school?.name)
        assertEquals(Reach.ANY_DISTRICT, middle.reach)
        assertEquals("Zoned", high.assigned?.name)
        assertEquals(live, finder.combine(emptyList(), live))
    }

    private fun high(name: String, away: Double, tenthGraders: Int?, district: String = whole.id) =
        school(name, 9..12, away, district).copy(students = if (tenthGraders == null) emptyMap() else mapOf(10 to tenthGraders))

    @Test
    fun skipsSmallProgramsForTheMainSchool() {
        fun find(vararg schools: SchoolLocation) = districtSchools(home, listOf(whole), schools.toList())[2]
        val empty = high("Blended", 0.01, 0)
        val main = high("Main", 0.02, 216)
        assertEquals("Main", find(empty, main, high("Largest", 0.05, 454)).nearest?.school?.name)
        assertEquals("Main", find(high("Tiny", 0.01, 21), main).nearest?.school?.name)
        // An empty grade doesn't make a second high school, but a small program does.
        assertEquals(Reach.ONLY_IN_DISTRICT, find(empty, main).reach)
        assertEquals(Reach.HOME_DISTRICT, find(high("Tiny", 0.01, 21), main).reach)
    }

    @Test
    fun keepsSmallSchoolsWithNothingBiggerInTheDistrict() {
        val rural = high("Rural", 0.01, 6)
        assertEquals("Rural", districtSchools(home, listOf(whole), listOf(rural, high("City", 0.02, 900, "1000009")))[2].nearest?.school?.name)
        assertEquals(listOf(rural), mainSchools(listOf(rural), 10))
        val unknown = high("Unknown", 0.01, null)
        assertEquals("Unknown", nearestSchools(home, listOf(unknown, high("Big", 0.02, 900))).high?.school?.name)
        assertEquals("Opening", nearestSchools(home, listOf(high("Opening", 0.01, 0))).high?.school?.name)
    }

    @Test
    fun saysHowSureItIs() {
        assertEquals("Only high school in the district (1.5 mi)", nearestNote("High", Reach.ONLY_IN_DISTRICT, "1.5 mi"))
        assertEquals("Nearest (2 mi), may be in another district", nearestNote("Middle", Reach.ANY_DISTRICT, "2 mi"))
    }
}
