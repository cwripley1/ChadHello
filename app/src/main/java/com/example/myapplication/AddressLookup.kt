package com.example.myapplication

import android.Manifest
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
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

/** Returns null if the phone can't get a fix in time. */
@RequiresPermission(Manifest.permission.ACCESS_FINE_LOCATION)
suspend fun currentLocation(context: Context): Location? {
    val manager = context.getSystemService(LocationManager::class.java)
    if (!LocationManagerCompat.isLocationEnabled(manager)) throw IOException("Location is turned off on this phone.")
    val provider = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        manager.hasProvider(LocationManager.FUSED_PROVIDER)
    ) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
    return withTimeoutOrNull(20_000) {
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            LocationManagerCompat.getCurrentLocation(
                manager, provider, signal, ContextCompat.getMainExecutor(context)
            ) { location: Location? -> if (continuation.isActive) continuation.resume(location) }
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
suspend fun geocoderAddress(context: Context, at: GeoPoint): String? {
    if (!Geocoder.isPresent()) throw IOException("This phone has no address service.")
    val geocoder = Geocoder(context)
    val addresses: List<Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { continuation ->
                geocoder.getFromLocation(at.lat, at.lon, 1, object : Geocoder.GeocodeListener {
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
    } else {
        withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(at.lat, at.lon, 1).orEmpty()
        }
    }
    return addresses.firstOrNull()?.getAddressLine(0)
}
