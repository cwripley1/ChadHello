package io.github.cwripley1.chadhello.botany

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** How many of Pl@ntNet's choices to show. */
private const val CHOICES = 3

/** The most photos Pl@ntNet takes of one plant. */
const val MAX_PHOTOS_PER_PLANT = 5

private const val PHOTO_PREFIX = "https://bs.plantnet.org/"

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
