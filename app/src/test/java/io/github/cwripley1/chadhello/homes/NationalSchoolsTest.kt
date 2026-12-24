package io.github.cwripley1.chadhello.homes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class NationalSchoolsTest {
    private fun school(name: String, low: String, high: String, asian: Int = 10) =
        """{"attributes":{"SCH_NAME":"$name","LSTATE":"TX ","GSLO":"$low","GSHI":"$high","G01":12,"G07":-1,"G10":null,"LATCOD":33.1,"LONCOD":-96.9,
        "AS":$asian,"TR":10,"WH":40,"HI":20,"BL":20,"AM":0,"HP":0}}"""

    @Test
    fun readsSchools() {
        val schools = parseNationalSchools(
            """{"features":[${school("OAK GROVE EL", "PK", "05")},${school("Oak High", "09", "12", asian = -1)},${school("Odd", "UG", "UG")}]}"""
        )
        assertEquals(listOf("Oak Grove Elementary", "Oak High"), schools.map { it.name })
        assertEquals(-1..5, schools[0].grades)
        assertEquals("TX", schools[0].state)
        assertEquals(mapOf(1 to 12), schools[0].students)
        assertEquals(StudentRaces(10, 10, 40, 20, 20, 0, 0), schools[0].stats.races)
        assertNull(schools[1].stats.races)
        assertThrows(IOException::class.java) { parseNationalSchools("""{"error":{}}""") }
    }

    @Test
    fun tidiesNames() {
        assertEquals("Oak Grove High School", tidySchoolName("OAK GROVE H S"))
        assertEquals("Oak Grove Junior High", tidySchoolName("OAK  GROVE J H"))
        assertEquals("PS 12 Oak", tidySchoolName("PS 12 OAK"))
        assertEquals("McDonald Elementary School", tidySchoolName("McDonald Elementary School"))
    }
}
