package io.github.cwripley1.chadhello.botany

import io.github.cwripley1.chadhello.homes.cityAndState
import io.github.cwripley1.chadhello.shared.KeyService
import io.github.cwripley1.chadhello.shared.keyProblem
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudePlantsTest {
    private fun reply(text: String, stopReason: String = "end_turn") = JSONObject()
        .put("stop_reason", stopReason)
        .put(
            "content", JSONArray()
                .put(JSONObject().put("type", "thinking").put("thinking", ""))
                .put(JSONObject().put("type", "text").put("text", text))
        ).toString()

    @Test
    fun readsPlants() {
        val text = """{"plants":[
            {"common_name":"Saguaro","scientific_name":"Carnegiea gigantea","confidence":"high"},
            {"common_name":"","scientific_name":"Opuntia","confidence":"unknown"},
            {"common_name":" ","scientific_name":"","confidence":"low"}]}"""
        assertEquals(
            listOf(
                PlantMatch("Saguaro", "Carnegiea gigantea", Confidence.HIGH),
                PlantMatch("Opuntia", "Opuntia", Confidence.LOW)
            ),
            parsePlants(reply(text))
        )
        assertTrue(parsePlants(reply("""{"plants":[]}""")).isEmpty())
    }

    @Test
    fun rejectsIncompleteAnswers() {
        assertThrows(IOException::class.java) { parsePlants(reply("""{"plants":[]}""", "refusal")) }
        assertThrows(IOException::class.java) { parsePlants(reply("""{"plants":[{"comm""", "max_tokens")) }
        assertThrows(IOException::class.java) { parsePlants(reply("I see a cactus.")) }
        assertThrows(IOException::class.java) { parsePlants("<html>") }
    }

    @Test
    fun sendsImagesBeforeTheQuestion() {
        val request = JSONObject(plantRequest(listOf("QUJD", "REVG"), ""))
        val content = request.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("QUJD", content.getJSONObject(0).getJSONObject("source").getString("data"))
        assertEquals("REVG", content.getJSONObject(1).getJSONObject("source").getString("data"))
        assertTrue("one main plant" in content.getJSONObject(2).getString("text"))
        assertEquals("json_schema", request.getJSONObject("output_config").getJSONObject("format").getString("type"))
        assertFalse(request.has("temperature"))
    }

    @Test
    fun explainsErrors() {
        val body = """{"type":"error","error":{"type":"invalid_request_error","message":"Spend limit reached"}}"""
        assertEquals("Claude returned an error (400): Spend limit reached", claudeErrorMessage(400, body))
        assertEquals("Claude returned an error (418).", claudeErrorMessage(418, "<html>"))
        assertTrue(claudeErrorMessage(401, "").startsWith("Claude didn't accept your key"))
    }

    @Test
    fun checksTheKeyFormat() {
        assertNull(keyProblem(KeyService.CLAUDE, "sk-ant-api03-" + "x".repeat(40)))
        assertNotNull(keyProblem(KeyService.CLAUDE, "sk-ant-admin01-" + "x".repeat(40)))
        assertNotNull(keyProblem(KeyService.CLAUDE, "sk-ant-api03-" + "x".repeat(40) + "\nmore"))
        assertNotNull(keyProblem(KeyService.CLAUDE, "hello"))
    }

    @Test
    fun addsThePlaceAsAHint() {
        assertEquals("Flagstaff, Arizona", cityAndState("Flagstaff", "Coconino County", "Arizona"))
        assertEquals("Coconino County, Arizona", cityAndState(null, "Coconino County", "Arizona"))
        assertNull(cityAndState(null, " ", null))
        assertFalse("near" in plantPrompt("  "))
        assertTrue("taken near Flagstaff, Arizona. Use that only as a hint" in plantPrompt(" Flagstaff,\nArizona "))
    }

    @Test
    fun asksClaudeToPick() {
        val request = JSONObject(
            pickRequest(listOf("MINE"), listOf("Bauhinia purpurea" to listOf("REF1"), "Bauhinia variegata" to emptyList()), "")
        )
        val content = request.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        val parts = (0 until content.length()).map { content.getJSONObject(it) }
            .map { it.optJSONObject("source")?.getString("data") ?: it.getString("text").take(28) }
        assertEquals(
            listOf("The user's photos, all of the", "MINE", "Choice 1: Bauhinia purpurea.", "REF1", "Choice 2: Bauhinia variegata"),
            parts.dropLast(1).map { if (it.startsWith("The user")) "The user's photos, all of the" else it }
        )
        assertTrue("treat it as unknown" in content.getJSONObject(content.length() - 1).getString("text"))
        val schema = request.getJSONObject("output_config").getJSONObject("format").getJSONObject("schema")
        assertEquals("[0,1,2]", schema.getJSONObject("properties").getJSONObject("choice").getJSONArray("enum").toString())
    }

    @Test
    fun readsThePick() {
        fun pick(choice: Int) = reply("""{"choice":$choice,"common_name":"Orchid tree","confidence":"medium","reason":" Narrow petals. ","next_photo":""}""")
        assertEquals(ClaudePick(1, "Orchid tree", Confidence.MEDIUM, "Narrow petals.", ""), parsePick(pick(2), 3))
        assertNull(parsePick(pick(0), 3).choice)
        assertEquals("", parsePick(pick(0), 3).commonName)
        assertThrows(IOException::class.java) { parsePick(pick(4), 3) }
        assertThrows(IOException::class.java) { parsePick(reply("{}"), 3) }
    }
}
