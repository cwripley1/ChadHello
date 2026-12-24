package io.github.cwripley1.chadhello.botany

import io.github.cwripley1.chadhello.finance.SIGN_IN_AGAIN
import io.github.cwripley1.chadhello.shared.KeyService
import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.signin.SERVER_URL
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

private const val SERVER_TROUBLE = "Your server is having trouble. Try again in a few minutes."

/** The name the server gives each service. */
private val KeyService.onServer: String
    get() = when (this) {
        KeyService.PLANTNET -> "plantnet"
        KeyService.CLAUDE -> "claude"
    }

/**
 * Where the user's keys are. [server] is null when the server can't be used, such as when signed out.
 * [worked] lists the services that answered through the server since Botany opened.
 */
data class KeyPlaces(val phone: Set<KeyService>, val server: Set<KeyService>?, val worked: Set<KeyService> = emptySet()) {
    val onServer: Set<KeyService> get() = server.orEmpty()

    /** Every service Botany can ask. The server's key is used when there are both. */
    val usable: Set<KeyService> get() = phone + onServer

    /** Keys only this phone has, which the server could keep instead. */
    val toMove: Set<KeyService> get() = if (server == null) emptySet() else phone - server

    /** Keys the phone still has although the server has them too. */
    val onBoth: Set<KeyService> get() = phone intersect onServer

    /** The phone's copies that can go, because a plant has identified through the server with them. */
    val deletable: Set<KeyService> get() = onBoth intersect worked
}

/** Where photos go, for the line under the button. */
fun destinations(places: KeyPlaces): String {
    val parts = KeyService.entries.filter { it in places.phone && it !in places.onServer }.map { it.label }.toMutableList()
    val viaServer = KeyService.entries.filter { it in places.onServer }
    if (viaServer.isNotEmpty()) parts += "your server, which passes them to " + viaServer.joinToString(" and ") { it.label }
    return parts.joinToString(" and ")
}

/**
 * Botany through this app's server, which keeps the user's Pl@ntNet and Claude keys so the phone needn't.
 * [token] gives the server session, or null without one. Every call throws [ServiceException] with a message to show.
 */
class ServerBotany(private val token: suspend () -> String?, private val address: String = SERVER_URL) {

    /** The services the server has a key for. */
    suspend fun keys(): Set<KeyService> {
        val reply = ask("GET", "/botany/keys")
        return KeyService.entries.filter { reply.optBoolean(it.onServer) }.toSet()
    }

    /** The server checks the key with its service before it saves it. */
    suspend fun saveKey(service: KeyService, key: String) {
        val body = JSONObject().put("service", service.onServer).put("key", key).toString().toByteArray()
        ask("PUT", "/botany/keys", body, "application/json", service)
    }

    suspend fun deleteKey(service: KeyService) {
        ask("DELETE", "/botany/keys/${service.onServer}", service = service)
    }

    fun plantNet(): PlantNetService = object : PlantNetService {
        override suspend fun identify(jpegs: List<ByteArray>): List<PlantNetMatch> =
            // The server passes on Pl@ntNet's own answer, with only the parts the app uses.
            parsePlantNet(photos("/botany/plantnet", photoFields("images", jpegs), KeyService.PLANTNET))
    }

    /** [place] is where the phone is now, or blank. */
    fun claude(place: String): ClaudeService = object : ClaudeService {
        override suspend fun identify(jpegs: List<ByteArray>): List<PlantMatch> {
            val reply = photos("/botany/claude/identify", photoFields("images", jpegs) + placeField(place), KeyService.CLAUDE)
            return answer(reply) { plantsIn(this) }
        }

        override suspend fun pick(jpegs: List<ByteArray>, choices: List<PickChoice>): ClaudePick {
            val fields = photoFields("images", jpegs) + placeField(place) +
                choices.map { FormField("choice", it.name) } +
                choices.flatMapIndexed { index, choice -> photoFields("reference${index + 1}", choice.jpegs, "choice${index + 1}-") }
            val reply = photos("/botany/claude/pick", fields, KeyService.CLAUDE)
            return answer(reply) { pickIn(this, choices.size) }
        }
    }

    private fun placeField(place: String) = listOf(FormField("place", place.replace(Regex("\\s+"), " ").trim().take(80)))

    private suspend fun photos(path: String, fields: List<FormField>, service: KeyService): String {
        val boundary = "chadhello-${UUID.randomUUID()}"
        return send("POST", path, formBody(fields, boundary), "multipart/form-data; boundary=$boundary", service)
    }

    /** Claude's answer as the server passed it on. */
    private fun <T> answer(reply: String, parse: JSONObject.() -> T): T = try {
        JSONObject(reply).parse()
    } catch (_: JSONException) {
        throw IOException("Unexpected answer")
    }

    private suspend fun ask(method: String, path: String, body: ByteArray? = null, type: String? = null, service: KeyService? = null): JSONObject =
        read(send(method, path, body, type, service)) { this }

    private fun <T> read(reply: String, parse: JSONObject.() -> T): T = try {
        JSONObject(reply).parse()
    } catch (_: JSONException) {
        throw ServiceException(SERVER_TROUBLE)
    }

    /** The reply, if the server answered 200. */
    private suspend fun send(method: String, path: String, body: ByteArray?, type: String?, service: KeyService?): String {
        val session = token() ?: throw ServiceException(SIGN_IN_AGAIN)
        val (status, reply) = try {
            request(address + path, method, body, type, session)
        } catch (_: IOException) {
            throw ServiceException("Couldn't reach your server. Check your connection and try again.")
        }
        if (status != 200) throw ServiceException(serverProblem(status, reply, service))
        return reply
    }

    private suspend fun request(url: String, method: String, body: ByteArray?, type: String?, session: String): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = 4_000
                connection.readTimeout = 90_000 // The server waits up to a minute for Pl@ntNet or Claude.
                connection.instanceFollowRedirects = false // Never pass the session along to another address.
                connection.setRequestProperty("authorization", "Bearer $session")
                if (body != null) {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(body.size) // The server needs the size up front.
                    connection.setRequestProperty("content-type", type)
                    connection.outputStream.use { it.write(body) }
                }
                val status = connection.responseCode
                val stream = if (status == 200) connection.inputStream else connection.errorStream
                status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } finally {
                connection.disconnect()
            }
        }
}

/** What to show when the server says no. [service] is the one the request was for, if any. */
fun serverProblem(status: Int, reply: String, service: KeyService?): String {
    val answer = try {
        JSONObject(reply)
    } catch (_: JSONException) {
        JSONObject()
    }
    return when (answer.optString("error")) {
        "signed_out" -> SIGN_IN_AGAIN
        "no_key" -> "Your server doesn't have your ${service?.label ?: "plant"} key anymore. Add it again."
        "invalid_key" -> serviceProblem(service, 401)
        "too_large" -> "These photos are too large to send to your server."
        "service_error" -> serviceProblem(KeyService.entries.firstOrNull { it.onServer == answer.optString("service") } ?: service, answer.optInt("status"))
        else -> if (status == 401) SIGN_IN_AGAIN else SERVER_TROUBLE
    }
}

/** The same messages as when the phone calls the service itself. 0 means it couldn't be reached or made no sense. */
private fun serviceProblem(service: KeyService?, status: Int): String = when {
    service == null -> SERVER_TROUBLE
    status == 0 -> "Your server couldn't get an answer from ${service.label}. Try again."
    service == KeyService.PLANTNET -> plantNetErrorMessage(status)
    else -> claudeErrorMessage(status, "")
}
