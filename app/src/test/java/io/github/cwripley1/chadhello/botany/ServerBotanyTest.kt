package io.github.cwripley1.chadhello.botany

import io.github.cwripley1.chadhello.finance.SIGN_IN_AGAIN
import io.github.cwripley1.chadhello.shared.FakeServer
import io.github.cwripley1.chadhello.shared.KeyService
import io.github.cwripley1.chadhello.shared.ServiceException
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerBotanyTest {
    private val fake = FakeServer()
    private var session: String? = "session"
    private val server = ServerBotany({ session }, fake.address)
    private val photo = "PHOTO".toByteArray()

    @After
    fun stop() = fake.close()

    private fun failure(action: suspend () -> Unit): String =
        assertThrows(ServiceException::class.java) { runBlocking { action() } }.message.orEmpty()

    @Test
    fun saysWhichKeysTheServerHas() = runBlocking {
        fake.replies += 200 to """{"plantnet":true,"claude":false}"""
        assertEquals(setOf(KeyService.PLANTNET), server.keys())
        assertEquals("GET /botany/keys HTTP/1.1", fake.requests.single().line)
        assertEquals("Bearer session", fake.requests.single().authorization)
    }

    @Test
    fun movesAKeyUnderTheServersNameForIt() = runBlocking {
        fake.replies += 200 to """{"ok":true}"""
        fake.replies += 200 to """{"ok":true}"""
        server.saveKey(KeyService.CLAUDE, "sk-ant-key")
        server.deleteKey(KeyService.PLANTNET)
        val body = JSONObject(fake.requests[0].body)
        assertEquals("PUT /botany/keys HTTP/1.1", fake.requests[0].line)
        assertEquals("claude sk-ant-key", "${body["service"]} ${body["key"]}")
        assertEquals("DELETE /botany/keys/plantnet HTTP/1.1", fake.requests[1].line)
    }

    @Test
    fun readsPlantNetsChoicesFromTheServer() = runBlocking {
        fake.replies += 200 to """{"results":[{"score":0.9,"species":{"scientificNameWithoutAuthor":"Carnegiea gigantea","commonNames":["Saguaro"]},"images":[]}]}"""
        val match = server.plantNet().identify(listOf(photo, photo)).single()
        assertEquals("Saguaro Carnegiea gigantea", "${match.commonName} ${match.scientificName}")
        val request = fake.requests.single()
        assertEquals("POST /botany/plantnet HTTP/1.1", request.line)
        assertEquals(2, Regex("name=\"images\"; filename=\"photo\\d.jpg\"").findAll(request.body).count())
        assertTrue(request.body.contains("PHOTO"))
    }

    @Test
    fun sendsTheChoicesAndTheirReferencePhotosForClaudesPick() = runBlocking {
        fake.replies += 200 to """{"choice":2,"common_name":"Palo verde","confidence":"high","reason":"Green bark.","next_photo":""}"""
        val choices = listOf(PickChoice("First one", listOf(photo)), PickChoice("Second one", listOf(photo, photo)))
        val pick = server.claude("Phoenix,  AZ").pick(listOf(photo), choices)
        assertEquals(ClaudePick(1, "Palo verde", Confidence.HIGH, "Green bark.", ""), pick)
        val body = fake.requests.single().body
        assertEquals("POST /botany/claude/pick HTTP/1.1", fake.requests.single().line)
        assertTrue(body.contains("name=\"place\"\r\n\r\nPhoenix, AZ\r\n"))
        assertTrue(body.indexOf("\r\n\r\nFirst one\r\n") < body.indexOf("\r\n\r\nSecond one\r\n"))
        assertEquals(1, Regex("name=\"reference1\"").findAll(body).count())
        assertEquals(2, Regex("name=\"reference2\"").findAll(body).count())
    }

    @Test
    fun readsClaudesOwnAnswer() = runBlocking {
        fake.replies += 200 to """{"plants":[{"common_name":"","scientific_name":"Agave","confidence":"medium"}]}"""
        assertEquals(listOf(PlantMatch("Agave", "Agave", Confidence.MEDIUM)), server.claude("").identify(listOf(photo)))
        assertEquals("POST /botany/claude/identify HTTP/1.1", fake.requests.single().line)
    }

    @Test
    fun aPickOutsideTheChoicesIsNoAnswer() {
        fake.replies += 200 to """{"choice":5,"common_name":"","confidence":"low","reason":"","next_photo":""}"""
        assertThrows(IOException::class.java) { runBlocking { server.claude("").pick(listOf(photo), listOf(PickChoice("A", emptyList()))) } }
    }

    @Test
    fun explainsWhatWentWrong() {
        fake.replies += 401 to """{"error":"signed_out"}"""
        assertEquals(SIGN_IN_AGAIN, failure { server.keys() })
        session = null
        assertEquals(SIGN_IN_AGAIN, failure { server.keys() })
        assertEquals(1, fake.requests.size) // Nothing is sent without a session.
    }

    @Test
    fun passesOnTheServicesOwnProblems() {
        assertEquals(plantNetErrorMessage(429), serverProblem(502, """{"error":"service_error","service":"plantnet","status":429}""", KeyService.PLANTNET))
        assertEquals(claudeErrorMessage(401, ""), serverProblem(400, """{"error":"invalid_key"}""", KeyService.CLAUDE))
        assertTrue(serverProblem(502, """{"error":"service_error","service":"claude","status":0}""", KeyService.CLAUDE).contains("Claude"))
        assertTrue(serverProblem(409, """{"error":"no_key"}""", KeyService.PLANTNET).contains("Pl@ntNet"))
        assertTrue(serverProblem(503, "<html>", null).contains("trouble"))
    }

    @Test
    fun aServerThatCantBeReachedSaysSo() {
        val gone = ServerBotany({ "session" }, "http://127.0.0.1:1")
        assertTrue(failure { gone.keys() }.contains("Couldn't reach your server"))
    }

    @Test
    fun usesTheServersKeysAndOffersToDeleteThePhonesOnlyOnceTheyWork() {
        val phone = setOf(KeyService.PLANTNET, KeyService.CLAUDE)
        val signedOut = KeyPlaces(phone, server = null)
        assertEquals(phone, signedOut.usable)
        assertTrue(signedOut.toMove.isEmpty())

        val moved = KeyPlaces(phone, server = phone)
        assertTrue(moved.toMove.isEmpty())
        assertEquals(phone, moved.onBoth)
        assertTrue(moved.deletable.isEmpty())

        val oneWorked = moved.copy(worked = setOf(KeyService.PLANTNET))
        assertEquals(setOf(KeyService.PLANTNET), oneWorked.deletable)

        val halfMoved = KeyPlaces(phone, server = setOf(KeyService.CLAUDE))
        assertEquals(setOf(KeyService.PLANTNET), halfMoved.toMove)
        assertFalse(KeyService.PLANTNET in halfMoved.onServer)
    }

    @Test
    fun saysWherePhotosGo() {
        assertEquals("Pl@ntNet and Claude", destinations(KeyPlaces(setOf(KeyService.PLANTNET, KeyService.CLAUDE), null)))
        assertEquals(
            "Pl@ntNet and your server, which passes them to Claude",
            destinations(KeyPlaces(setOf(KeyService.PLANTNET, KeyService.CLAUDE), setOf(KeyService.CLAUDE)))
        )
        assertEquals("your server, which passes them to Pl@ntNet and Claude", destinations(KeyPlaces(emptySet(), setOf(KeyService.PLANTNET, KeyService.CLAUDE))))
    }

    @Test
    fun onlyAnswersThroughTheServerShowItWorks() {
        val got = PlantResult(emptyList(), emptyList(), Answer.Got(emptyList()), Answer.NotAsked, Answer.Failed("No"))
        assertEquals(setOf(KeyService.PLANTNET), workedThroughServer(got, setOf(KeyService.PLANTNET, KeyService.CLAUDE)))
        assertTrue(workedThroughServer(got, emptySet()).isEmpty())
    }
}
