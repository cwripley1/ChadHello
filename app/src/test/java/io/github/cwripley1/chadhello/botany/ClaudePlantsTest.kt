package io.github.cwripley1.chadhello.botany

import io.github.cwripley1.chadhello.homes.cityAndState
import io.github.cwripley1.chadhello.shared.KeyService
import io.github.cwripley1.chadhello.shared.keyProblem
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudePlantsTest {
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
            plantsIn(JSONObject(text))
        )
        assertTrue(plantsIn(JSONObject("""{"plants":[]}""")).isEmpty())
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
    }

    @Test
    fun readsThePick() {
        fun pick(choice: Int) = JSONObject("""{"choice":$choice,"common_name":"Orchid tree","confidence":"medium","reason":" Narrow petals. ","next_photo":""}""")
        assertEquals(ClaudePick(1, "Orchid tree", Confidence.MEDIUM, "Narrow petals.", ""), pickIn(pick(2), 3))
        assertNull(pickIn(pick(0), 3).choice)
        assertEquals("", pickIn(pick(0), 3).commonName)
        assertThrows(IOException::class.java) { pickIn(pick(4), 3) }
    }
}
