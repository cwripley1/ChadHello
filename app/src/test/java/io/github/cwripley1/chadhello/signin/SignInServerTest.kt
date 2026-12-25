package io.github.cwripley1.chadhello.signin

import io.github.cwripley1.chadhello.shared.FakeServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInServerTest {
    private val fake = FakeServer()
    private val replies = fake.replies
    private val requests = fake.requests
    private val server = SignInServer(fake.address)
    private val problems = mutableListOf<Exception>()

    @After
    fun stop() = fake.close()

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
        assertFalse(result.serverFull)
        assertTrue(problems.isEmpty())
    }

    @Test
    fun aFullServerStillSignsInAndSaysItsFull() {
        replies += 200 to """{"nonce":"code"}"""
        replies += 403 to """{"error":"server_full"}"""
        val result = signInAs()
        assertEquals("Sam", result.name)
        assertNull(result.session)
        assertTrue(result.serverFull)
    }

    @Test
    fun saysWhyBotanyAndFinanceCantUseTheServer() {
        assertNull(serverNeed("Sam", expired = false, hasSession = true, full = false))
        assertTrue(serverNeed(null, expired = false, hasSession = false, full = false)!!.startsWith("Sign in with Google"))
        assertTrue(serverNeed("Sam", expired = true, hasSession = false, full = false)!!.contains("ran out"))
        assertTrue(serverNeed("Sam", expired = false, hasSession = false, full = true)!!.contains("is full"))
        assertTrue(serverNeed("Sam", expired = false, hasSession = false, full = false)!!.contains("sign out"))
    }

    @Test
    fun signsInWithoutTheServerWhenItsDown() {
        fake.close()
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
