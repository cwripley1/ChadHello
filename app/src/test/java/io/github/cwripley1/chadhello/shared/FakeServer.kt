package io.github.cwripley1.chadhello.shared

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** Stands in for this app's server on this computer. Answers each request with the next reply. */
class FakeServer : AutoCloseable {
    class Request(val line: String, val authorization: String?, val body: String)

    val replies: MutableList<Pair<Int, String>> = Collections.synchronizedList(mutableListOf())
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    private val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    val address = "http://127.0.0.1:${socket.localPort}"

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

    override fun close() = socket.close()
}
