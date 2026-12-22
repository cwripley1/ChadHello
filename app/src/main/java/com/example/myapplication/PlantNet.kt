package com.example.myapplication

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

// "all" lets Pl@ntNet pick the most relevant regional plant list.
private const val IDENTIFY_URL =
    "https://my-api.plantnet.org/v2/identify/all?include-related-images=true&nb-results=1&lang=en&api-key="
private const val PHOTO_PREFIX = "https://bs.plantnet.org/"

/** Asks Pl@ntNet for the one plant in a photo, using the user's own key. */
class PlantNet(private val apiKey: String) {

    /** Null if Pl@ntNet sees no plant. */
    suspend fun identify(jpeg: ByteArray): PlantNetMatch? = withContext(Dispatchers.IO) {
        val (status, reply) = try {
            post(jpeg)
        } catch (_: IOException) {
            // Java's own message can include the address, which holds the key.
            throw ServiceException("Couldn't reach Pl@ntNet. Check your connection and try again.")
        }
        when (status) {
            200 -> parsePlantNet(reply)
            404 -> null
            else -> throw ServiceException(plantNetErrorMessage(status))
        }
    }

    private fun post(jpeg: ByteArray): Pair<Int, String> {
        val boundary = "chadhello-${UUID.randomUUID()}"
        val connection = URL(IDENTIFY_URL + apiKey).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.instanceFollowRedirects = false // Never pass the key along to another address.
            connection.setRequestProperty("content-type", "multipart/form-data; boundary=$boundary")
            connection.outputStream.use { it.write(plantNetBody(jpeg, boundary)) }
            val status = connection.responseCode
            val stream = if (status == 200) connection.inputStream else connection.errorStream
            return status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }
}

fun plantNetBody(jpeg: ByteArray, boundary: String): ByteArray = ByteArrayOutputStream().apply {
    write("--$boundary\r\n".toByteArray())
    write("Content-Disposition: form-data; name=\"images\"; filename=\"photo.jpg\"\r\n".toByteArray())
    write("Content-Type: image/jpeg\r\n\r\n".toByteArray())
    write(jpeg)
    write("\r\n--$boundary--\r\n".toByteArray())
}.toByteArray()

fun parsePlantNet(reply: String): PlantNetMatch? {
    try {
        val top = JSONObject(reply).getJSONArray("results").optJSONObject(0) ?: return null
        val species = top.getJSONObject("species")
        val photo = top.optJSONArray("images")?.optJSONObject(0)
        val url = photo?.optJSONObject("url")?.optString("m").orEmpty()
        val author = photo?.optString("author").orEmpty().ifBlank { "Unknown photographer" }
        val license = photo?.optString("license").orEmpty().replace("cc-by-sa", "CC BY-SA").ifBlank { "license not given" }
        return PlantNetMatch(
            commonName = species.optJSONArray("commonNames")?.optString(0)?.takeIf { it.isNotBlank() },
            scientificName = species.getString("scientificNameWithoutAuthor"),
            score = top.getDouble("score"),
            reference = if (url.startsWith(PHOTO_PREFIX)) ReferencePhoto(url, "$author / Pl@ntNet, $license") else null
        )
    } catch (_: JSONException) {
        throw IOException("Unexpected answer")
    }
}

fun plantNetErrorMessage(status: Int): String = when (status) {
    401, 403 -> "Pl@ntNet didn't accept your key. Check that it's right and that \"Expose my API key\" is off in your Pl@ntNet settings."
    429 -> "You've used today's free Pl@ntNet identifications. Try again tomorrow."
    in 500..599 -> "Pl@ntNet is having trouble. Try again in a few minutes."
    else -> "Pl@ntNet returned an error ($status)."
}

/** Null if the photo can't be loaded; the match is still useful without it. */
suspend fun loadReference(reference: ReferencePhoto): ImageBitmap? = withContext(Dispatchers.IO) {
    val connection = URL(reference.url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        if (connection.responseCode != 200) null
        else connection.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
    } catch (_: IOException) {
        null
    } finally {
        connection.disconnect()
    }
}
