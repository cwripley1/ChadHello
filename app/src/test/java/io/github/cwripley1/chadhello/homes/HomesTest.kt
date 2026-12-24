package io.github.cwripley1.chadhello.homes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import kotlin.math.cos

class HomesTest {
    private val here = GeoPoint(33.31, -112.03)

    /** A square lot, given by its edges in meters east and north of [here]. */
    private fun lot(west: Double, south: Double, size: Double) =
        listOf(0.0 to 0.0, 0.0 to size, size to size, size to 0.0, 0.0 to 0.0).map { (x, y) ->
            GeoPoint(
                here.lat + (south + y) / METERS_PER_DEGREE,
                here.lon + (west + x) / (METERS_PER_DEGREE * cos(Math.toRadians(here.lat)))
            )
        }

    private fun feature(address: String, ring: List<GeoPoint>) =
        """{"attributes":{"ADDRESS":"$address","APN":"301-76-621"},
           "geometry":{"rings":[[${ring.joinToString { "[${it.lon},${it.lat}]" }}]]}}"""

    @Test
    fun distanceIsZeroInsideLot() = assertEquals(0.0, distanceToLotMeters(here, listOf(lot(-10.0, -10.0, 20.0))), 0.0)

    @Test
    fun distanceIsToNearestEdgeOrCorner() {
        assertEquals(15.0, distanceToLotMeters(here, listOf(lot(15.0, -10.0, 20.0))), 0.01)
        assertEquals(50.0, distanceToLotMeters(here, listOf(lot(30.0, 40.0, 20.0))), 0.01)
    }

    @Test
    fun parsesHomesNearestFirstAndSkipsBlankAddresses() {
        val homes = parseHomes(
            """{"features":[${feature("100 S 26TH ST   PHOENIX  85048", lot(30.0, 40.0, 20.0))},
                ${feature(" ", lot(-5.0, -5.0, 10.0))},
                ${feature("2535 E TAXIDEA WAY   PHOENIX  85048", lot(15.0, -10.0, 20.0))}]}""",
            here
        )
        assertEquals(listOf("2535 E Taxidea Way", "100 S 26th St"), homes.map { it.street })
        assertEquals("https://www.zillow.com/homes/2535-E-Taxidea-Way,-Phoenix,-AZ-85048_rb/", homes[0].zillowUrl)
        assertEquals("https://maps.mcassessor.maricopa.gov/?esearch=30176621&slayer=0&exprnum=0", homes[0].countyUrl)
    }

    @Test
    fun reportsServerErrors() {
        assertThrows(IOException::class.java) { parseHomes("""{"error":{"code":400,"message":"bad"}}""", here) }
    }
}
