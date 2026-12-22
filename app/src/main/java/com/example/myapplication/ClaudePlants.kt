package com.example.myapplication

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val MESSAGES_URL = "https://api.anthropic.com/v1/messages"
private const val API_VERSION = "2026-10-21"
private const val MODEL = "claude-haiku-5-5"

private const val PROMPT =
    "List each different living plant you can recognize in this photo. Name the species when you're confident, " +
        "and otherwise just the genus or family. Don't guess a species to seem precise. Use \"low\" confidence when " +
        "similar plants are easy to confuse with it. Return an empty list if there are no plants you can recognize."

private const val SAME_PLANT_PROMPT =
    "These photos all show the same plant, from different distances or angles. Identify that one plant and ignore any " +
        "others in the background. Use details from every photo, such as flowers, fruit, leaves and bark. Name the species " +
        "when you're confident, and otherwise just the genus or family. Don't guess a species to seem precise. Use \"low\" " +
        "confidence when similar plants are easy to confuse with it. Return a list with that one plant, or an empty list " +
        "if you can't recognize it."

/** Asks Claude for every plant in one photo, or for the one plant that several photos share, on the account the key belongs to. [place] is where the phone is now, or blank. */
class ClaudePlants(private val apiKey: String, private val place: String) {
    suspend fun identify(jpegs: List<ByteArray>): List<PlantMatch> = withContext(Dispatchers.IO) {
        val body = plantRequest(jpegs.map { Base64.encodeToString(it, Base64.NO_WRAP) }, place)
        val (status, reply) = try {
            post(body)
        } catch (_: IOException) {
            throw ServiceException("Couldn't reach Claude. Check your connection and try again.")
        }
        if (status != 200) throw ServiceException(claudeErrorMessage(status, reply))
        parsePlants(reply)
    }

    private fun post(body: String): Pair<Int, String> {
        val connection = URL(MESSAGES_URL).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.instanceFollowRedirects = false // Never pass the key along to another address.
            connection.setRequestProperty("content-type", "application/json")
            connection.setRequestProperty("anthropic-version", API_VERSION)
            connection.setRequestProperty("x-api-key", apiKey)
            connection.outputStream.use { it.write(body.toByteArray()) }
            val status = connection.responseCode
            val stream = if (status == 200) connection.inputStream else connection.errorStream
            return status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }
}

fun plantPrompt(place: String, photos: Int): String {
    val question = if (photos == 1) PROMPT else SAME_PLANT_PROMPT
    val cleaned = place.replace(Regex("\\s+"), " ").trim().take(80)
    return if (cleaned.isEmpty()) question
    else "$question The photo may have been taken near $cleaned. Use that only as a hint, because gardens often have " +
        "plants from elsewhere."
}

fun plantRequest(jpegsBase64: List<String>, place: String): String {
    fun text() = JSONObject().put("type", "string")
    val plant = JSONObject()
        .put("type", "object")
        .put(
            "properties", JSONObject()
                .put("common_name", text())
                .put("scientific_name", text())
                .put("confidence", text().put("enum", JSONArray(listOf("low", "medium", "high"))))
        )
        .put("required", JSONArray(listOf("common_name", "scientific_name", "confidence")))
        .put("additionalProperties", false)
    val schema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("plants", JSONObject().put("type", "array").put("items", plant)))
        .put("required", JSONArray(listOf("plants")))
        .put("additionalProperties", false)
    val content = JSONArray()
    for (data in jpegsBase64) {
        val source = JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", data)
        content.put(JSONObject().put("type", "image").put("source", source))
    }
    content.put(JSONObject().put("type", "text").put("text", plantPrompt(place, jpegsBase64.size)))
    return JSONObject()
        .put("model", MODEL)
        .put("max_tokens", 4096) // Includes the model's thinking.
        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        .put(
            "output_config", JSONObject()
                .put("effort", "low")
                .put("format", JSONObject().put("type", "json_schema").put("schema", schema))
        )
        .toString()
}

/** Throws [IOException] if Claude didn't give a complete answer for this photo. */
fun parsePlants(reply: String): List<PlantMatch> {
    try {
        val message = JSONObject(reply)
        // A refusal or a cut-off reply isn't guaranteed to match the format.
        if (message.optString("stop_reason") != "end_turn") throw IOException("Incomplete answer")
        val blocks = message.getJSONArray("content")
        val text = (0 until blocks.length()).map { blocks.getJSONObject(it) }
            .filter { it.optString("type") == "text" }
            .joinToString("") { it.getString("text") }
        val plants = JSONObject(text).getJSONArray("plants")
        return (0 until plants.length()).map { plants.getJSONObject(it) }.mapNotNull { plant ->
            val common = plant.optString("common_name").trim()
            val scientific = plant.optString("scientific_name").trim()
            if (common.isEmpty() && scientific.isEmpty()) return@mapNotNull null
            PlantMatch(
                commonName = common.ifEmpty { scientific },
                scientificName = scientific.ifEmpty { common },
                confidence = when (plant.optString("confidence")) {
                    "high" -> Confidence.HIGH
                    "medium" -> Confidence.MEDIUM
                    else -> Confidence.LOW
                }
            )
        }
    } catch (_: JSONException) {
        throw IOException("Unexpected answer")
    }
}

fun claudeErrorMessage(status: Int, reply: String): String {
    val detail = try {
        JSONObject(reply).optJSONObject("error")?.optString("message").orEmpty()
    } catch (_: JSONException) {
        ""
    }
    return when (status) {
        401 -> "Claude didn't accept your key. It may be mistyped, expired or revoked. Remove it and add another."
        402 -> "Your Claude API account has a billing problem. Check its credits in the Claude Console."
        403 -> "Your key isn't allowed to do this. Check it in the Claude Console."
        429 -> "You've reached a rate or spending limit on your Claude API account. Try again later or check the Claude Console."
        500, 504, 529 -> "Claude is busy or having trouble. Try again in a minute."
        else -> "Claude returned an error ($status)" + if (detail.isEmpty()) "." else ": ${detail.take(200)}"
    }
}
