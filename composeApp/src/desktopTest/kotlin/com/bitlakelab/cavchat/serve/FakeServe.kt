package com.bitlakelab.cavchat.serve

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A stand-in for `cavs-mesh serve` on a loopback port: the routes the app uses, with the answers
 * the tests set, and every request recorded. `/v1/events` streams what [sendEvent] queues.
 */
class FakeServe(
    val token: String = "test-token",
    var api: Int = 1,
    var version: String = "0.7.0",
) : AutoCloseable {
    class Request(val method: String, val path: String, val query: String?, val auth: String?, val contentType: String?, val body: ByteArray) {
        val text: String get() = body.decodeToString()
        val json: JsonObject get() = Json.parseToJsonElement(text) as JsonObject
    }

    val requests = CopyOnWriteArrayList<Request>()
    @Volatile var catalog: String = """{"version":4,"models":[]}"""
    @Volatile var models: List<JsonObject> = emptyList()
    @Volatile var status: String = """{"api":1,"version":"0.7.0","resident":[],"loading":null,"pulls":[],"streams":0}"""
    /** The pull's events, as SSE `event: data` pairs; a pull answers with them, in order. */
    @Volatile var pullEvents: List<Pair<String, String>> = emptyList()
    /** Milliseconds between a pull's events. */
    @Volatile var pullStepMs: Long = 0
    @Volatile var chatChunks: List<String> = emptyList()
    @Volatile var chatError: Pair<Int, String>? = null
    @Volatile var transcription: String = """{"text":"hello"}"""
    @Volatile var speech: ByteArray = ByteArray(0)
    /** Licence texts by model id (`GET /v1/models/{id}/license`, a serve with model sources). */
    @Volatile var licenses: Map<String, String> = emptyMap()

    /** What `POST /v1/models/resolve` answers. */
    @Volatile var resolved: Pair<Int, String> = 404 to """{"error":{"message":"no route","code":"not_found"}}"""

    private val eventQueues = CopyOnWriteArrayList<LinkedBlockingQueue<String>>()
    @Volatile var eventSnapshot: List<Pair<String, String>> = listOf(
        "installed" to """{"models":[]}""",
        "status" to """{"resident":[],"loading":null}""",
    )
    val eventConnections get() = eventConnectionCount
    @Volatile private var eventConnectionCount = 0

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        createContext("/") { ex -> runCatching { handle(ex) }.onFailure { runCatching { ex.close() } } }
        start()
    }

    val url: String = "http://127.0.0.1:${server.address.port}"

    /** Writes a state file for this serve, as serve does when it is ready. */
    fun writeState(folder: File, pid: Long = ProcessHandle.current().pid(), withApi: Boolean = true) {
        folder.mkdirs()
        val o = buildJsonObject {
            put("pid", pid); put("url", url); put("token", token); put("version", version)
            if (withApi) put("api", api)
        }
        File(folder, "serve.json").writeText(o.toString())
    }

    /** Queues an event for every open `/v1/events` stream. */
    fun sendEvent(name: String, data: String) {
        eventQueues.forEach { it.put("event: $name\ndata: $data\n\n") }
    }

    /** Ends every open `/v1/events` stream (serve stopped, or the link dropped). */
    fun dropEvents() {
        eventQueues.forEach { it.put(END) }
    }

    fun installedModel(id: String, version: String = "v1", size: Long = 1000) = buildJsonObject {
        put("id", id); put("object", "model"); put("version", version); put("size_bytes", size)
    }

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.path
        val body = ex.requestBody.readBytes()
        val req = Request(ex.requestMethod, path, ex.requestURI.rawQuery, ex.requestHeaders.getFirst("Authorization"), ex.requestHeaders.getFirst("Content-Type"), body)
        requests += req
        if (path == "/health") return text(ex, 200, "ok")
        if (req.auth != "Bearer $token") return text(ex, 401, """{"error":{"message":"bad token","type":"invalid_request_error","code":"invalid_api_key"}}""")
        when {
            path == "/v1/catalog" -> text(ex, 200, catalog)
            path == "/v1/models" && req.method == "GET" -> text(ex, 200, buildJsonObject {
                put("object", "list"); put("data", buildJsonArray { models.forEach { add(it) } })
            }.toString())
            path == "/v1/status" -> text(ex, 200, status)
            path.startsWith("/v1/models/") && path.endsWith("/license") && req.method == "GET" -> {
                val id = java.net.URLDecoder.decode(path.removePrefix("/v1/models/").removeSuffix("/license"), "UTF-8")
                licenses[id]?.let { text(ex, 200, it) }
                    ?: text(ex, 404, """{"error":{"message":"no licence","type":"invalid_request_error","code":"not_found"}}""")
            }
            path == "/v1/models/resolve" -> text(ex, resolved.first, resolved.second)
            path == "/v1/models/pull" -> sse(ex) { send ->
                pullEvents.forEach { (n, d) -> if (pullStepMs > 0) Thread.sleep(pullStepMs); send("event: $n\ndata: $d\n\n") }
            }
            path.startsWith("/v1/models/") && req.method == "DELETE" -> {
                val id = java.net.URLDecoder.decode(path.removePrefix("/v1/models/"), "UTF-8")
                models = models.filterNot { (it["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content == id }
                ex.sendResponseHeaders(204, -1); ex.close()
            }
            path == "/v1/chat/completions" -> {
                val err = chatError
                if (err != null) return text(ex, err.first, err.second)
                sse(ex) { send -> chatChunks.forEach { send("data: $it\n\n") }; send("data: [DONE]\n\n") }
            }
            path == "/v1/audio/transcriptions" -> text(ex, 200, transcription)
            path == "/v1/audio/speech" -> {
                ex.responseHeaders.add("Content-Type", "audio/wav")
                ex.sendResponseHeaders(200, speech.size.toLong()); ex.responseBody.use { it.write(speech) }
            }
            path == "/v1/events" && api >= 1 -> {
                val q = LinkedBlockingQueue<String>()
                eventQueues += q
                eventConnectionCount++
                try {
                    sse(ex) { send ->
                        eventSnapshot.forEach { (n, d) -> send("event: $n\ndata: $d\n\n") }
                        while (true) {
                            val next = q.poll(15, TimeUnit.SECONDS) ?: ": keep-alive\n\n"
                            if (next == END) break
                            send(next)
                        }
                    }
                } finally {
                    eventQueues -= q
                }
            }
            else -> text(ex, 404, """{"error":{"message":"no route","type":"invalid_request_error","code":"not_found"}}""")
        }
    }

    private fun text(ex: HttpExchange, status: Int, body: String) {
        val bytes = body.encodeToByteArray()
        ex.responseHeaders.add("Content-Type", if (body.startsWith("{")) "application/json" else "text/plain")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun sse(ex: HttpExchange, block: ((String) -> Unit) -> Unit) {
        ex.responseHeaders.add("Content-Type", "text/event-stream")
        ex.sendResponseHeaders(200, 0)
        val out = ex.responseBody
        try {
            block { s -> out.write(s.encodeToByteArray()); out.flush() }
        } finally {
            runCatching { out.close() }
        }
    }

    override fun close() {
        dropEvents()
        server.stop(0)
    }

    companion object {
        private const val END = "\u0000end"
    }
}
