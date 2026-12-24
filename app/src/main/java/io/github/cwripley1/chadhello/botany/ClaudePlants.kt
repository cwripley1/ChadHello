package io.github.cwripley1.chadhello.botany

import android.util.Base64
import io.github.cwripley1.chadhello.shared.ServiceException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MESSAGES_URL = "https://api.anthropic.com/v1/messages"
private const val API_VERSION = "2026-10-21"
const val CLAUDE_MODEL = "claude-haiku-5-5"

private const val PROMPT =
    "Identify the one main plant shown here. If there are several photos, they all show that same plant from different " +
        "distances or angles. Ignore other plants in the background. Use details from every photo, such as the overall " +
        "shape, how leaves attach to the branch, both sides of the leaf, flowers and fruit. Name the species when " +
        "you're confident, and otherwise just the genus or family. Don't guess a species to seem precise. Use \"low\" " +
        "confidence when similar plants are easy to confuse with it. Return a list with that one plant, or an empty " +
        "list if you can't recognize it."

private const val PICK_PROMPT =
    "Which numbered choice is the user's plant? Compare details you can actually see: overall shape, leaf shape and how " +
        "leaves attach, petal width and shape, stamens, fruit and bark. The reference photos may show different parts " +
        "or growing conditions, so weigh what you know of each species as well. The order of the choices means nothing. " +
        "Judge only from what is large and sharp enough to see in the user's photos. If a part is too small, far away, " +
        "dark or blurry, or isn't shown, treat it as unknown: don't describe it, and don't assume it looks the way the " +
        "chosen species should. Never describe something seen only in a reference photo as if it were on the user's plant. " +
        "Answer 0 if none of them fits. Use \"low\" confidence if the photos don't show what separates the choices. " +
        "In common_name, give the plain English name most people in the United States use for the plant you chose, " +
        "never the scientific name, or leave it empty for 0. " +
        "In reason, give one short sentence in everyday words naming only details clearly visible in the user's photos that decided it. " +
        "If they don't fully settle it, say what couldn't be seen. In next_photo, give one short " +
        "sentence saying which photo of the plant would help most to be sure, or leave it empty if you're already sure."

/** One species for Claude to consider, with its reference photos as JPEGs. */
class PickChoice(val name: String, val jpegs: List<ByteArray>)

/** Asks Claude which plant one or more photos show, on the account the key belongs to. [place] is where the phone is now, or blank. */
class ClaudePlants(private val apiKey: String, private val place: String) : ClaudeService {
    override suspend fun identify(jpegs: List<ByteArray>): List<PlantMatch> =
        withContext(Dispatchers.IO) { parsePlants(ask(plantRequest(jpegs.map(::encode), place))) }

    override suspend fun pick(jpegs: List<ByteArray>, choices: List<PickChoice>): ClaudePick =
        withContext(Dispatchers.IO) {
            val named = choices.map { it.name to it.jpegs.map(::encode) }
            parsePick(ask(pickRequest(jpegs.map(::encode), named, place)), choices.size)
        }

    private fun encode(jpeg: ByteArray) = Base64.encodeToString(jpeg, Base64.NO_WRAP)

    private fun ask(body: String): String {
        val (status, reply) = try {
            post(body)
        } catch (_: IOException) {
            throw ServiceException("Couldn't reach Claude. Check your connection and try again.")
        }
        if (status != 200) throw ServiceException(claudeErrorMessage(status, reply))
        return reply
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

fun plantPrompt(place: String): String = PROMPT + placeHint(place)

private fun placeHint(place: String): String {
    val cleaned = place.replace(Regex("\\s+"), " ").trim().take(80)
    return if (cleaned.isEmpty()) ""
    else " The photo may have been taken near $cleaned. Use that only as a hint, because gardens often have " +
        "plants from elsewhere."
}

private fun text(text: String) = JSONObject().put("type", "text").put("text", text)

private fun image(jpegBase64: String) = JSONObject().put("type", "image").put(
    "source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", jpegBase64)
)

private fun confidenceType() = JSONObject().put("type", "string").put("enum", JSONArray(listOf("low", "medium", "high")))

private fun objectType(vararg properties: Pair<String, JSONObject>) = JSONObject()
    .put("type", "object")
    .put("properties", JSONObject().apply { properties.forEach { (name, type) -> put(name, type) } })
    .put("required", JSONArray(properties.map { it.first }))
    .put("additionalProperties", false)

private fun request(content: JSONArray, schema: JSONObject): String = JSONObject()
    .put("model", CLAUDE_MODEL)
    .put("max_tokens", 4096) // Includes the model's thinking.
    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
    .put(
        "output_config", JSONObject()
            .put("effort", "low")
            .put("format", JSONObject().put("type", "json_schema").put("schema", schema))
    )
    .toString()

fun plantRequest(jpegsBase64: List<String>, place: String): String {
    val content = JSONArray()
    jpegsBase64.forEach { content.put(image(it)) }
    content.put(text(plantPrompt(place)))
    val string = JSONObject().put("type", "string")
    val plant = objectType("common_name" to string, "scientific_name" to string, "confidence" to confidenceType())
    return request(content, objectType("plants" to JSONObject().put("type", "array").put("items", plant)))
}

/** Leaves out Pl@ntNet's scores, so Claude judges the photos instead of repeating the top score. */
fun pickRequest(jpegsBase64: List<String>, choices: List<Pair<String, List<String>>>, place: String): String {
    val content = JSONArray().put(text("The user's photos, all of the same plant:"))
    jpegsBase64.forEach { content.put(image(it)) }
    choices.forEachIndexed { index, (name, photos) ->
        val label = if (photos.isEmpty()) " (no reference photo)" else ". Reference photos:"
        content.put(text("Choice ${index + 1}: $name$label"))
        photos.forEach { content.put(image(it)) }
    }
    content.put(text(PICK_PROMPT + placeHint(place)))
    val string = JSONObject().put("type", "string")
    return request(
        content,
        objectType(
            "choice" to JSONObject().put("type", "integer").put("enum", JSONArray((0..choices.size).toList())),
            "common_name" to string,
            "confidence" to confidenceType(),
            "reason" to string,
            "next_photo" to string
        )
    )
}

/** The JSON Claude answered with. Throws [IOException] if it didn't give a complete answer. */
private fun <T> readAnswer(reply: String, read: (JSONObject) -> T): T {
    try {
        val message = JSONObject(reply)
        // A refusal or a cut-off reply isn't guaranteed to match the format.
        if (message.optString("stop_reason") != "end_turn") throw IOException("Incomplete answer")
        val blocks = message.getJSONArray("content")
        val text = (0 until blocks.length()).map { blocks.getJSONObject(it) }
            .filter { it.optString("type") == "text" }
            .joinToString("") { it.getString("text") }
        return read(JSONObject(text))
    } catch (_: JSONException) {
        throw IOException("Unexpected answer")
    }
}

private fun confidence(answer: JSONObject) = when (answer.optString("confidence")) {
    "high" -> Confidence.HIGH
    "medium" -> Confidence.MEDIUM
    else -> Confidence.LOW
}

fun parsePlants(reply: String): List<PlantMatch> = readAnswer(reply, ::plantsIn)

/** The plants in Claude's answer, which the server passes on as it is. */
fun plantsIn(answer: JSONObject): List<PlantMatch> {
    val plants = answer.getJSONArray("plants")
    return (0 until plants.length()).map { plants.getJSONObject(it) }.mapNotNull { plant ->
        val common = plant.optString("common_name").trim()
        val scientific = plant.optString("scientific_name").trim()
        if (common.isEmpty() && scientific.isEmpty()) null
        else PlantMatch(common.ifEmpty { scientific }, scientific.ifEmpty { common }, confidence(plant))
    }
}

fun parsePick(reply: String, choices: Int): ClaudePick = readAnswer(reply) { pickIn(it, choices) }

/** Claude's pick in its answer, which the server passes on as it is. Throws [IOException] if it isn't one of the [choices]. */
fun pickIn(answer: JSONObject, choices: Int): ClaudePick {
    val number = answer.getInt("choice")
    if (number !in 0..choices) throw IOException("Unexpected answer")
    return ClaudePick(
        choice = if (number == 0) null else number - 1,
        commonName = if (number == 0) "" else answer.optString("common_name").trim(),
        confidence = confidence(answer),
        reason = answer.optString("reason").trim(),
        nextPhoto = answer.optString("next_photo").trim()
    )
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
