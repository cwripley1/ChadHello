package com.example.myapplication

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

class SignInServerTest {
    private class Request(val line: String, val authorization: String?, val body: String)

    /** Answers each request with the next reply. */
    private val replies = Collections.synchronizedList(mutableListOf<Pair<Int, String>>())
    private val requests = Collections.synchronizedList(mutableListOf<Request>())
    private val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val server = SignInServer("http://127.0.0.1:${socket.localPort}")
    private val problems = mutableListOf<Exception>()

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = try { socket.accept() } catch (_: IOException) { return@thread }
                client.use {
                    val input = it.getInputStream().bufferedReader()
                    val line = input.readLine() ?: return@use
                    val headers = generateSequence { input.readLine()?.takeIf(String::isNotEmpty) }
                        .associate { header -> header.substringBefore(':').lowercase() to header.substringAfter(": ") }
                    val body = CharArray(headers["content-length"]?.toInt() ?: 0).also { chars -> input.read(chars) }
                    requests += Request(line, headers["authorization"], String(body))
                    val (status, reply) = replies.removeAt(0)
                    it.getOutputStream().write("HTTP/1.1 $status X\r\nLocation: http://127.0.0.1:1/\r\nContent-Length: ${reply.length}\r\nConnection: close\r\n\r\n$reply".toByteArray())
                }
            }
        }
    }

    @After
    fun stop() = socket.close()

    private var nonceForGoogle: String? = "unset"

    private fun signInAs(name: String = "Sam") = runBlocking {
        signIn(server, { problems += it }) { nonce ->
            nonceForGoogle = nonce
            GoogleAccount(name, "id-token")
        }
    }

    @Test
    fun signsInWithTheServersCode() {
        replies += 200 to """{"nonce":"code"}"""
        replies += 200 to """{"token":"secret","expiresAt":123}"""
        val result = signInAs()
        assertEquals("Sam", result.name)
        assertEquals("secret", result.session?.token)
        assertEquals(123L, result.session?.expiresAt)
        assertEquals("code", nonceForGoogle)
        assertEquals(listOf("POST /auth/nonce HTTP/1.1", "POST /auth/google HTTP/1.1"), requests.map { it.line })
        assertEquals("""{"idToken":"id-token"}""", requests[1].body)
        assertTrue(problems.isEmpty())
    }

    @Test
    fun anAccountTheServerDoesntAcceptStillSignsInQuietly() {
        replies += 200 to """{"nonce":"code"}"""
        replies += 403 to """{"error":"not_allowed"}"""
        val result = signInAs()
        assertEquals("Sam", result.name)
        assertNull(result.session)
        assertTrue(problems.isEmpty())
    }

    @Test
    fun signsInWithoutTheServerWhenItsDown() {
        socket.close()
        val result = signInAs()
        assertEquals("Sam", result.name)
        assertNull(result.session)
        assertNull(nonceForGoogle)
        assertEquals(1, problems.size)
    }

    @Test
    fun signsInWithoutASessionWhenTheServerFailsPartway() {
        for (reply in listOf(503 to """{"error":"try_again"}""", 401 to "{}", 200 to "<html>", 200 to "{}", 302 to "")) {
            replies += 200 to """{"nonce":"code"}"""
            replies += reply
            assertNull("$reply", signInAs().session)
        }
        assertEquals(5, problems.size)
    }

    @Test
    fun neverSendsTheTokenWithoutACode() {
        replies += 429 to """{"error":"too_many_tries"}"""
        assertNull(signInAs().session)
        assertEquals(1, requests.size)
    }

    @Test
    fun errorsNeverHoldTheReply() {
        replies += 200 to """{"nonce":"code"}"""
        replies += 200 to """{"token":"secret"}"""
        signInAs()
        assertFalse(problems.single().toString().contains("secret"))
    }

    @Test
    fun aGoogleProblemStillStopsSigningIn() {
        replies += 200 to """{"nonce":"code"}"""
        replies += 200 to """{"nonce":"code"}"""
        assertThrows(IllegalStateException::class.java) {
            runBlocking { signIn(server, { problems += it }) { error("Google failed") } }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { signIn(server, { problems += it }) { throw CancellationException() } }
        }
        assertTrue(problems.isEmpty())
    }

    @Test
    fun signsOutWithTheToken() {
        replies += 200 to """{"ok":true}"""
        runBlocking { server.signOut("secret") }
        assertEquals("POST /auth/sign-out HTTP/1.1", requests.single().line)
        assertEquals("Bearer secret", requests.single().authorization)
    }

    @Test
    fun onlyARealSessionCanExpire() {
        assertFalse(hasExpired(null, 1000))
        assertFalse(hasExpired(1001, 1000))
        assertTrue(hasExpired(1000, 1000))
    }
}
