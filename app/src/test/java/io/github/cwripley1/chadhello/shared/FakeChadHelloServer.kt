package io.github.cwripley1.chadhello.shared

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections

/**
 * Stands in for ChadHello's server on this computer, for screen tests. Each route answers with a set reply,
 * such as `server["GET /botany/keys"] = 200 to """{"plantnet":true}"""`. Anything else gets 404 and is listed
 * in [unanswered], so a test can say which request it didn't expect. Never holds real keys or bank data.
 */
class FakeChadHelloServer : AutoCloseable {
    private val routes = Collections.synchronizedMap(mutableMapOf<String, Pair<Int, String>>())
    /** Every request, as "METHOD /path", in order. */
    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val unanswered: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val http = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        createContext("/") { exchange ->
            val route = "${exchange.requestMethod} ${exchange.requestURI.path}"
            exchange.requestBody.readBytes()
            requests += route
            val (status, body) = routes[route] ?: (404 to """{"error":"not_found"}""").also { unanswered += route }
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    val address = "http://127.0.0.1:${http.address.port}"

    operator fun set(route: String, reply: Pair<Int, String>) {
        routes[route] = reply
    }

    override fun close() = http.stop(0)
}
