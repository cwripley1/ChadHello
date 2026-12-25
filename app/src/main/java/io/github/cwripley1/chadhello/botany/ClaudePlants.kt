package io.github.cwripley1.chadhello.botany

import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** The model the server asks. Named in the PDF report, so keep it the same as the server's. */
const val CLAUDE_MODEL = "claude-haiku-5-5"

/** One species for Claude to consider, with its reference photos as JPEGs. */
class PickChoice(val name: String, val jpegs: List<ByteArray>)

private fun confidence(answer: JSONObject) = when (answer.optString("confidence")) {
    "high" -> Confidence.HIGH
    "medium" -> Confidence.MEDIUM
    else -> Confidence.LOW
}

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
