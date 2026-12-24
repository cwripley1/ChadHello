package io.github.cwripley1.chadhello.homes

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Calls the real services with an arbitrary Phoenix point, never the phone's own location. */
@RunWith(AndroidJUnit4::class)
class AddressLookupTest {
    private val point = GeoPoint(33.31, -112.03)

    @Test
    fun parcelMapFindsThreeHomes() = runBlocking {
        val homes = nearestHomes(point)
        homes.forEach { Log.i("AddressLookupTest", "parcel: $it") }
        assertEquals(3, homes.size)
    }

    @Test
    fun androidFindsAnAddress() = runBlocking {
        val address = geocoderAddress(InstrumentationRegistry.getInstrumentation().targetContext, point)
        Log.i("AddressLookupTest", "geocoder: $address")
        assertNotNull(address)
    }
}
