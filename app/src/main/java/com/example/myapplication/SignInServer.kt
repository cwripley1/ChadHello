package com.example.myapplication

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val SERVER_URL = "https://chadhello.cwripley1.workers.dev"

/** Proves to the server who the user is. [expiresAt] is in seconds since 1970. */
class ServerSession(val token: String, val expiresAt: Long)

class GoogleAccount(val name: String, val idToken: String)

/** [session] is null if the server is down or doesn't accept this account. The app works without one. */
class SignedIn(val name: String, val session: ServerSession?)

/** This app's own server, in the server folder. Every call throws [IOException] if it can't be reached or fails. */
class SignInServer(private val address: String = SERVER_URL) {

    /** A one-time code for Google to put inside the ID token, so a stolen token can't be used again. */
    suspend fun nonce(): String = read(post("/auth/nonce")) { getString("nonce") }

    /** Null if the server doesn't accept this account. */
    suspend fun signIn(idToken: String): ServerSession? {
        val reply = post("/auth/google", body = JSONObject().put("idToken", idToken).toString())
        if (reply.first == 403) return null
        return read(reply) { ServerSession(getString("token"), getLong("expiresAt")) }
    }

    suspend fun signOut(token: String) {
        read(post("/auth/sign-out", token = token)) {}
    }

    /** Errors never include the reply, because it could hold a token. */
    private fun <T> read(reply: Pair<Int, String>, parse: JSONObject.() -> T): T {
        val (status, text) = reply
        if (status != 200) throw IOException("The server answered $status")
        return try {
            JSONObject(text).parse()
        } catch (_: JSONException) {
            throw IOException("The server's answer made no sense")
        }
    }

    private suspend fun post(path: String, body: String = "", token: String? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
        val connection = URL(address + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            // Short, because signing in waits for this even when the server is down.
            connection.connectTimeout = 4_000
            connection.readTimeout = 8_000
            connection.doOutput = true
            connection.instanceFollowRedirects = false // Never pass a token along to another address.
            connection.setRequestProperty("content-type", "application/json")
            token?.let { connection.setRequestProperty("authorization", "Bearer $it") }
            connection.outputStream.use { it.write(body.toByteArray()) }
            val status = connection.responseCode
            val stream = if (status == 200) connection.inputStream else connection.errorStream
            status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Signs in with Google, then with the server. Only a Google problem stops it: without the server, the user is still
 * greeted by name. [google] gets the server's one-time code, or null if there isn't one.
 */
suspend fun signIn(server: SignInServer, onServerProblem: (Exception) -> Unit, google: suspend (nonce: String?) -> GoogleAccount): SignedIn {
    suspend fun <T> optional(call: suspend () -> T): T? = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onServerProblem(e)
        null
    }

    val nonce = optional { server.nonce() }
    val account = google(nonce)
    // The server refuses a token without its own code, so there's no point in sending one.
    val session = if (nonce == null) null else optional { server.signIn(account.idToken) }
    return SignedIn(account.name, session)
}
