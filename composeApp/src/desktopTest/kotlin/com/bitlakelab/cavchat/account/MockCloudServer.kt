package com.bitlakelab.cavchat.account

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * [FakeCloud] over real HTTP on 127.0.0.1: the API's session endpoints and Firebase's three, on
 * one port, plus `/_mock/requests` listing what was sent: for the end-to-end and UI tests.
 */
class MockCloudServer(port: Int = 0, clock: () -> Long = System::currentTimeMillis) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
    val url: String = "http://127.0.0.1:${server.address.port}"
    private val fake = FakeCloud(clock, webBase = url)

    init {
        server.createContext("/") { ex -> ex.use { serve(it) } }
        server.executor = Executors.newCachedThreadPool { r -> Thread(r, "mock-cloud").apply { isDaemon = true } }
        server.start()
    }

    /** Reads or changes the fake while no request is being served. */
    fun <T> fake(block: (FakeCloud) -> T): T = synchronized(fake) { block(fake) }

    override fun close() = server.stop(0)

    private fun serve(ex: HttpExchange) {
        val path = ex.requestURI.rawPath
        val query = ex.requestURI.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }
            .associate { URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8) }
        val body = ex.requestBody.readBytes().decodeToString()
        if (ex.requestMethod == "GET" && path == "/_mock/requests") return json(ex, requestLog())
        val headers = ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
        val res = fake { it.handle(FakeCloud.Request(ex.requestMethod, path, query, headers, body)) }
        val bytes = res.body.encodeToByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(res.status, if (res.status == 204 || bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty() && res.status != 204) ex.responseBody.write(bytes)
    }

    /** What the apps sent so far (method, path, headers; bodies of the API calls), for checking by hand. */
    private fun requestLog(): String = fake { f ->
        kotlinx.serialization.json.buildJsonArray {
            f.requests.forEach { r ->
                add(kotlinx.serialization.json.buildJsonObject {
                    put("method", kotlinx.serialization.json.JsonPrimitive(r.method))
                    put("path", kotlinx.serialization.json.JsonPrimitive(r.path))
                    put("headers", kotlinx.serialization.json.JsonObject(r.headers.filterKeys { it.startsWith("x-") }.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }))
                    if (r.path.startsWith("/v1/sessions")) put("body", kotlinx.serialization.json.JsonPrimitive(r.body))
                })
            }
        }.toString()
    }

    private fun json(ex: HttpExchange, text: String) {
        val bytes = text.encodeToByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.write(bytes)
    }
}
