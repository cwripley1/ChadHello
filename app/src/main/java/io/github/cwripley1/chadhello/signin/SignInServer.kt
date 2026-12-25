package io.github.cwripley1.chadhello.signin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

const val SERVER_URL = "https://chadhello.cwripley1.workers.dev"

/** Proves to the server who the user is. [expiresAt] is in seconds since 1970. */
class ServerSession(val token: String, val expiresAt: Long)

class GoogleAccount(val name: String, val idToken: String)

/**
 * [session] is null if the server is down or doesn't accept this account. The app works without one.
 * [serverFull] means the server refused because it already has as many accounts as it takes.
 */
class SignedIn(val name: String, val session: ServerSession?, val serverFull: Boolean = false)

/** The server already has as many accounts as it takes, so it refused a new one. */
class ServerFullException : IOException("The server is full")

/** This app's own server, in the server folder. Every call throws [IOException] if it can't be reached or fails. */
class SignInServer(private val address: String = SERVER_URL) {

    /** A one-time code for Google to put inside the ID token, so a stolen token can't be used again. */
    suspend fun nonce(): String = read(post("/auth/nonce")) { getString("nonce") }

    /** Null if the server doesn't accept this account. Throws [ServerFullException] if it's full. */
    suspend fun signIn(idToken: String): ServerSession? {
        val reply = post("/auth/google", body = JSONObject().put("idToken", idToken).toString())
        if (reply.first == 403) {
            if (errorIn(reply.second) == "server_full") throw ServerFullException()
            return null
        }
        return read(reply) { ServerSession(getString("token"), getLong("expiresAt")) }
    }

    suspend fun signOut(token: String) {
        read(post("/auth/sign-out", token = token)) {}
    }

    private fun errorIn(reply: String): String = try {
        JSONObject(reply).optString("error")
    } catch (_: JSONException) {
        ""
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

    // A short wait, because signing in waits for this even when the server is down.
    private suspend fun post(path: String, body: String = "", token: String? = null): Pair<Int, String> =
        requestServer(address + path, "POST", body, token, readTimeout = 8_000)
}

/** Sends one request to this app's server, and returns its status and reply. */
suspend fun requestServer(url: String, method: String, body: String?, token: String?, readTimeout: Int): Pair<Int, String> = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = method
        connection.connectTimeout = 4_000
        connection.readTimeout = readTimeout
        connection.instanceFollowRedirects = false // Never pass a token along to another address.
        token?.let { connection.setRequestProperty("authorization", "Bearer $it") }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("content-type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status == 200) connection.inputStream else connection.errorStream
        status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    } finally {
        connection.disconnect()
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
    var full = false
    // The server refuses a token without its own code, so there's no point in sending one.
    val session = if (nonce == null) null else optional {
        try {
            server.signIn(account.idToken)
        } catch (_: ServerFullException) {
            full = true
            null
        }
    }
    return SignedIn(account.name, session, full)
}
