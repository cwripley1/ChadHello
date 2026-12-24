package io.github.cwripley1.chadhello.homes

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.cos

private const val PARCEL_QUERY_URL =
    "https://maps.phoenix.gov/pub/rest/services/Public/COUNTY_PARCELS/MapServer/3/query"

/** A fresh, high-accuracy fix, or null if the phone can't get one in time. */
@RequiresPermission(Manifest.permission.ACCESS_FINE_LOCATION)
suspend fun currentLocation(context: Context): Location? {
    val manager = context.getSystemService(LocationManager::class.java)
    if (!LocationManagerCompat.isLocationEnabled(manager)) throw IOException("Location is turned off on this phone.")
    val provider = fusedProvider(manager) ?: LocationManager.GPS_PROVIDER
    // The default quality saves power and may skip GPS, which is too coarse to pick out one house.
    // A fix can be up to 30 seconds old, which could be a house or two back, so only take a fresh one.
    return nextFix(context, manager, provider, LocationRequestCompat.QUALITY_HIGH_ACCURACY, 20_000)
}

/** The phone's city and state, like "Flagstaff, Arizona", or null if it can't tell. Needs only approximate location. */
@RequiresPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
suspend fun currentCity(context: Context): String? {
    val manager = context.getSystemService(LocationManager::class.java)
    if (!LocationManagerCompat.isLocationEnabled(manager)) return null
    val provider = fusedProvider(manager)
        ?: LocationManager.NETWORK_PROVIDER.takeIf { it in manager.allProviders } ?: return null
    fun age(location: Location) = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
    val last = manager.getLastKnownLocation(provider)
    // An hour-old location is fine for a city, and saves waiting.
    val location = last?.takeIf { age(it) < 3_600_000_000_000 }
        ?: nextFix(context, manager, provider, LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY, 10_000)
        ?: return null
    val address = geocode(context, GeoPoint(location.latitude, location.longitude)) ?: return null
    return cityAndState(address.locality, address.subAdminArea, address.adminArea)
}

/** Uses the county where there's no city, and leaves out whatever is missing. */
fun cityAndState(city: String?, county: String?, state: String?): String? =
    listOfNotNull((city ?: county)?.trim(), state?.trim()).filter { it.isNotEmpty() }
        .joinToString(", ").ifEmpty { null }

private fun fusedProvider(manager: LocationManager): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && manager.hasProvider(LocationManager.FUSED_PROVIDER))
        LocationManager.FUSED_PROVIDER else null

/** The next location at most 2 seconds old, or null if none comes in time. */
@RequiresPermission(anyOf = [Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION])
private suspend fun nextFix(
    context: Context, manager: LocationManager, provider: String, quality: Int, timeoutMillis: Long
): Location? {
    val request = LocationRequestCompat.Builder(1_000).setQuality(quality).build()
    val oldestAllowed = SystemClock.elapsedRealtimeNanos() - 2_000_000_000
    return withTimeoutOrNull(timeoutMillis) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : LocationListenerCompat {
                @SuppressLint("MissingPermission") // Only registered once this function has the permission.
                override fun onLocationChanged(location: Location) {
                    if (location.elapsedRealtimeNanos < oldestAllowed || !continuation.isActive) return
                    LocationManagerCompat.removeUpdates(manager, this)
                    continuation.resume(location)
                }
            }
            continuation.invokeOnCancellation { LocationManagerCompat.removeUpdates(manager, listener) }
            LocationManagerCompat.requestLocationUpdates(
                manager, provider, request, ContextCompat.getMainExecutor(context), listener
            )
        }
    }
}

/** Single-family homes near a point, nearest first, from the City of Phoenix parcel map. */
suspend fun nearestHomes(from: GeoPoint, count: Int = 3): List<Home> = withContext(Dispatchers.IO) {
    var homes = emptyList<Home>()
    for (radius in listOf(100.0, 400.0)) {
        // Lots past the radius may be missing from the box, so only trust those within it.
        homes = parseHomes(queryParcels(from, radius), from).filter { it.distanceMeters <= radius }
        if (homes.size >= count) break
    }
    homes.take(count)
}

private fun queryParcels(from: GeoPoint, radiusMeters: Double): String {
    val dLat = radiusMeters / METERS_PER_DEGREE
    val dLon = dLat / cos(Math.toRadians(from.lat))
    val body = mapOf(
        "f" to "json",
        "where" to "PROPERTY_USE_GROUP='01'", // single-family residential
        "geometry" to "${from.lon - dLon},${from.lat - dLat},${from.lon + dLon},${from.lat + dLat}",
        "geometryType" to "esriGeometryEnvelope",
        "spatialRel" to "esriSpatialRelIntersects",
        "inSR" to "4326",
        "outSR" to "4326",
        "outFields" to "ADDRESS,APN",
        "returnGeometry" to "true"
    ).entries.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }

    // POST keeps the location out of the URL.
    val connection = URL(PARCEL_QUERY_URL).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.doOutput = true
        connection.outputStream.use { it.write(body.toByteArray()) }
        if (connection.responseCode != 200) throw IOException("Parcel map returned ${connection.responseCode}")
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

/** Android's own best-guess address, or null if it has none. */
suspend fun geocoderAddress(context: Context, at: GeoPoint): AndroidAddress? {
    val address = geocode(context, at) ?: return null
    val line = address.getAddressLine(0) ?: return null
    val point = if (address.hasLatitude() && address.hasLongitude()) GeoPoint(address.latitude, address.longitude) else at
    return AndroidAddress(line, point, distanceMeters(at, point))
}

private suspend fun geocode(context: Context, at: GeoPoint): Address? {
    val geocoder = geocoder(context)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        awaitAddress { geocoder.getFromLocation(at.lat, at.lon, 1, it) }
    } else {
        withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(at.lat, at.lon, 1)?.firstOrNull()
        }
    }
}

/** Looks up a typed or pasted address, or null if Android can't find that house. */
suspend fun findAddress(context: Context, typed: String): AndroidAddress? {
    val query = addressQuery(typed)
    val geocoder = geocoder(context)
    val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        awaitAddress { geocoder.getFromLocationName(query, 1, it) }
    } else {
        withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            geocoder.getFromLocationName(query, 1)?.firstOrNull()
        }
    } ?: return null
    val line = address.getAddressLine(0) ?: return null
    if (!address.hasLatitude() || !address.hasLongitude()) return null
    // Android falls back to the street or city when it can't find the house, which could be in another zone.
    return AndroidAddress(line, GeoPoint(address.latitude, address.longitude), 0.0)
        .takeIf { isSameHouse(query, it.street) }
}

private fun geocoder(context: Context): Geocoder {
    if (!Geocoder.isPresent()) throw IOException("This phone has no address service.")
    return Geocoder(context)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private suspend fun awaitAddress(request: (Geocoder.GeocodeListener) -> Unit): Address? {
    val addresses = withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine<List<Address>> { continuation ->
            request(object : Geocoder.GeocodeListener {
                override fun onGeocode(results: MutableList<Address>) {
                    if (continuation.isActive) continuation.resume(results)
                }

                override fun onError(message: String?) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(IOException(message ?: "Address lookup failed"))
                    }
                }
            })
        }
    } ?: throw IOException("Address lookup timed out")
    return addresses.firstOrNull()
}
