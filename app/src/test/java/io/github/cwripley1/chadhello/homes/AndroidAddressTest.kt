package io.github.cwripley1.chadhello.homes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidAddressTest {
    private fun address(line: String) = AndroidAddress(line, GeoPoint(33.31, -112.03), 0.0)

    @Test
    fun splitsStreetFromArea() {
        val address = address("2535 E Taxidea Way, Phoenix, AZ 85048, USA")
        assertEquals("2535 E Taxidea Way", address.street)
        assertEquals("Phoenix, AZ 85048", address.area)
        assertEquals("https://www.zillow.com/homes/2535-E-Taxidea-Way,-Phoenix,-AZ-85048_rb/", address.zillowUrl)
    }

    @Test
    fun hasNoZillowLinkWithoutAHouseNumber() {
        assertNull(address("8X57+2G Phoenix, AZ, USA").zillowUrl)
        assertNull(address("E Taxidea Way, Phoenix, AZ 85048, USA").zillowUrl)
    }

    @Test
    fun handlesASinglePart() {
        assertEquals("Arizona", address("Arizona, USA").street)
        assertEquals("", address("Arizona, USA").area)
    }

    @Test
    fun tidiesPastedAddresses() {
        assertEquals("2535 E Taxidea Way, Phoenix, AZ 85048", addressQuery(" 2535 E Taxidea Way,\nPhoenix,  AZ 85048 "))
        assertEquals("2535 E Taxidea Way Phoenix AZ 85048", addressQuery("2535 E Taxidea Way Phoenix AZ 85048"))
        assertEquals("2535 E Taxidea Way, Arizona", addressQuery("2535 E Taxidea Way"))
    }

    @Test
    fun matchesOnlyTheSameHouse() {
        assertTrue(isSameHouse("2535 East Taxidea Way, Phoenix, AZ", "2535 E Taxidea Way"))
        assertTrue(isSameHouse("4100 N 24th St", "4100 N 24TH ST"))
        assertFalse(isSameHouse("2535 E Taxidea Way", "2537 E Taxidea Way"))
        assertFalse(isSameHouse("2535 E Taxidea Way", "2535 E Desert Way"))
        assertFalse(isSameHouse("2535 E Taxidea Way", "E Taxidea Way"))
        assertFalse(isSameHouse("Phoenix, AZ", "Phoenix"))
    }
}
