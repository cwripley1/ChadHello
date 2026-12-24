package io.github.cwripley1.chadhello.botany

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.cwripley1.chadhello.shared.ServiceException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

private const val CHOICES = 3

/** The most photos Pl@ntNet takes of one plant. */
const val MAX_PHOTOS_PER_PLANT = 5

// "all" lets Pl@ntNet pick the most relevant regional plant list.
private const val IDENTIFY_URL =
    "https://my-api.plantnet.org/v2/identify/all?include-related-images=true&nb-results=$CHOICES&lang=en&api-key="
private const val PHOTO_PREFIX = "https://bs.plantnet.org/"

/** Asks Pl@ntNet which plant one or more photos show, using the user's own key. */
class PlantNet(private val apiKey: String) : PlantNetService {

    override suspend fun identify(jpegs: List<ByteArray>): List<PlantNetMatch> = withContext(Dispatchers.IO) {
        val (status, reply) = try {
            post(jpegs)
        } catch (_: IOException) {
            // Java's own message can include the address, which holds the key.
            throw ServiceException("Couldn't reach Pl@ntNet. Check your connection and try again.")
        }
        when (status) {
            200 -> parsePlantNet(reply)
            404 -> emptyList()
            else -> throw ServiceException(plantNetErrorMessage(status))
        }
    }

    private fun post(jpegs: List<ByteArray>): Pair<Int, String> {
        val boundary = "chadhello-${UUID.randomUUID()}"
        val connection = URL(IDENTIFY_URL + apiKey).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.instanceFollowRedirects = false // Never pass the key along to another address.
            connection.setRequestProperty("content-type", "multipart/form-data; boundary=$boundary")
            connection.outputStream.use { it.write(plantNetBody(jpegs, boundary)) }
            val status = connection.responseCode
            val stream = if (status == 200) connection.inputStream else connection.errorStream
            return status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }
}

fun plantNetBody(jpegs: List<ByteArray>, boundary: String): ByteArray = formBody(photoFields("images", jpegs), boundary)

/** One part of a form: a JPEG when [jpeg] is set, or else [text]. */
class FormField(val name: String, val text: String = "", val jpeg: ByteArray? = null, val filename: String = "")

/** Each photo as a field called [name], with numbered file names. */
fun photoFields(name: String, jpegs: List<ByteArray>, prefix: String = "photo"): List<FormField> =
    jpegs.mapIndexed { index, jpeg -> FormField(name, jpeg = jpeg, filename = "$prefix${index + 1}.jpg") }

/** The fields as multipart form data, which sends photos without encoding them as text. */
fun formBody(fields: List<FormField>, boundary: String): ByteArray = ByteArrayOutputStream().apply {
    fields.forEach { field ->
        write("--$boundary\r\n".toByteArray())
        if (field.jpeg != null) {
            write("Content-Disposition: form-data; name=\"${field.name}\"; filename=\"${field.filename}\"\r\n".toByteArray())
            write("Content-Type: image/jpeg\r\n\r\n".toByteArray())
            write(field.jpeg)
        } else {
            write("Content-Disposition: form-data; name=\"${field.name}\"\r\n\r\n".toByteArray())
            write(field.text.toByteArray())
        }
        write("\r\n".toByteArray())
    }
    write("--$boundary--\r\n".toByteArray())
}.toByteArray()

fun parsePlantNet(reply: String): List<PlantNetMatch> {
    try {
        val results = JSONObject(reply).getJSONArray("results")
        return (0 until results.length()).map { parseChoice(results.getJSONObject(it)) }.take(CHOICES)
    } catch (_: JSONException) {
        throw IOException("Unexpected answer")
    }
}

private fun parseChoice(choice: JSONObject): PlantNetMatch {
    val species = choice.getJSONObject("species")
    val images = choice.optJSONArray("images")
    val photos = (0 until (images?.length() ?: 0)).mapNotNull { images?.optJSONObject(it)?.let(::parseReference) }
    return PlantNetMatch(
        commonName = species.optJSONArray("commonNames")?.optString(0)?.takeIf { it.isNotBlank() },
        scientificName = species.getString("scientificNameWithoutAuthor"),
        score = choice.getDouble("score"),
        references = pickReferences(photos)
    )
}

private fun parseReference(photo: JSONObject): ReferencePhoto? {
    val url = photo.optJSONObject("url")?.optString("m").orEmpty()
    if (!url.startsWith(PHOTO_PREFIX)) return null
    val author = photo.optString("author").ifBlank { "Unknown photographer" }
    val license = photo.optString("license").replace("cc-by-sa", "CC BY-SA").ifBlank { "license not given" }
    return ReferencePhoto(url, "$author / Pl@ntNet, $license", photo.optString("organ"))
}

fun plantNetErrorMessage(status: Int): String = when (status) {
    401, 403 -> "Pl@ntNet didn't accept your key. Check that it's right and that \"Expose my API key\" is off in your Pl@ntNet settings."
    429 -> "You've used today's free Pl@ntNet identifications. Try again tomorrow."
    in 500..599 -> "Pl@ntNet is having trouble. Try again in a few minutes."
    else -> "Pl@ntNet returned an error ($status)."
}

/** Null if the photo can't be loaded; the match is still useful without it. */
suspend fun loadReference(reference: ReferencePhoto): Bitmap? = withContext(Dispatchers.IO) {
    val connection = URL(reference.url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        if (connection.responseCode != 200) null
        else connection.inputStream.use { BitmapFactory.decodeStream(it) }
    } catch (_: IOException) {
        null
    } finally {
        connection.disconnect()
    }
}
