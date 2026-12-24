package io.github.cwripley1.chadhello.homes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SchoolRatingsTest {
    private val ratings = parseRatings(File("src/main/assets/school_ratings.csv").readText())

    @Test
    fun everyAssignedSchoolHasARating() {
        val zoned = File("src/main/assets/school_zones.txt").readLines()
            .filter { it.startsWith("zone ") }.map { it.drop(7) }
        val missing = (zoned + "Desert Vista High" + "Mountain Pointe High").filter { it !in ratings }
        assertTrue("No rating for $missing", missing.isEmpty())
        assertTrue(ratings.values.all { it in 1..10 })
    }

    @Test
    fun levelsChangeAtSixAndEight() = assertEquals(
        listOf(ScoreLevel.LOW, ScoreLevel.MEDIUM, ScoreLevel.MEDIUM, ScoreLevel.HIGH, ScoreLevel.HIGH),
        listOf(5, 6, 7, 8, 10).map(::scoreLevel)
    )
}
