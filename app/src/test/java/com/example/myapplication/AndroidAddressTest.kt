package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
