package com.bitlakelab.cavchat.p2p

import com.bitlakelab.cavchat.cavcode.local.CertificatePayload
import com.bitlakelab.cavchat.cavcode.remote.DuplexStream
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeByteArray
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * An in-memory cavchat-p2p engine for tests, answering as the real one does (ENGINE_API.md) the
 * commands a client sends, while the test plays the network: [onDial] decides what a dial reaches
 * and gets the host's end of the stream; [Stream.route] changes where it runs; [die] makes the
 * engine vanish like a sidecar that exited. For local sessions (§5) it takes certificates
 * ([refuseCertificate]), browses, reports [peerFound] and [peerLost], and [onDialLocal] decides
 * what a `dial_local` reaches and which certificate the host shows.
 */
class FakeEngineBackend(
    private val scope: CoroutineScope,
    val endpointId: String = "c".repeat(64),
) : P2pBackend {
    /** Every command, in order, with its parameters. */
    val calls = mutableListOf<Pair<String, JsonObject>>()

    /** The key `start` makes when none is given (base64url of 32 bytes). */
    var madeKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

    /** Keys `start` refuses with `INVALID_ARGS` (a message naming `secret_key`, as the engine's does). */
    var refusedKeys = emptySet<String>()

    /** Relay URLs `start` refuses with `INVALID_ARGS` besides those a release engine refuses (not `https://`). */
    var refusedRelays = emptySet<String>()

    /** What a dial reaches: a host that takes the stream, or null for `UNREACHABLE`. */
    var onDial: (suspend (Dial) -> Answer?)? = null

    /** New streams deliver the host's bytes only after this completes, when set (a slow path). */
    var holdNewStreams: CompletableDeferred<Unit>? = null

    /** A dial waits for this before it replies (its `stream_opened` already sent), when set. */
    var holdDialReply: CompletableDeferred<Unit>? = null

    /** A reason `local_config` refuses a certificate with (`CERT_INVALID`), or null to take it. */
    var refuseCertificate: (String) -> String? = { null }

    /** What a `dial_local` reaches: the host's certificate fields and what it does with its end, or null for `UNREACHABLE`. */
    var onDialLocal: (suspend (Dial) -> LocalAnswer?)? = null

    /** The certificate the engine holds, as `local_config` took it. */
    var certificate: String? = null
        private set
    var revoked: List<String> = emptyList()
        private set
    var browsing = false
        private set

    var closed = false
        private set
    var started = false
        private set

    val streams = mutableMapOf<Long, Stream>()
    private val events = Channel<RawEvent>(Channel.UNLIMITED)
    private var dead = false
    private var next = 1L

    class Dial(val endpointId: String, val relayUrl: String?, val directAddrs: List<String>, val tag: String?)

    /** A host that took a dial: the route the connection starts on, and what it does with its end. */
    class Answer(val route: EngineRoute = EngineRoute("direct", "private"), val accept: suspend (DuplexStream) -> Unit)

    /** A host that took a local dial: its verified certificate fields (`acct`, `dev`, `sid`, `role`, `exp`) and what it does with its end. */
    class LocalAnswer(val peer: JsonObject, val accept: suspend (DuplexStream) -> Unit)

    inner class Stream(val id: Long, val tag: String?, val dial: Dial, var route: EngineRoute, val peer: JsonObject? = null) {
        private val toHost = ByteChannel()
        private val toClient = ByteChannel()
        var open = true
            private set

        /** The code the client closed it with, if it did. */
        var closedWith: Long? = null
            private set

        /** Bytes the host writes reach the client only after this completes, when set (a slow path). */
        var holdToClient: CompletableDeferred<Unit>? = null

        /** The host's end. Closing it closes the connection (the client sees `peer_closed`). */
        val hostEnd: DuplexStream = object : DuplexStream {
            override val input = toHost
            override val output = toClient
            override fun close() = closeFromHost(0)
        }

        internal fun startPump() = scope.launch {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = runCatching { toClient.readAvailable(buffer, 0, buffer.size) }.getOrDefault(-1)
                if (n < 0) break
                if (n == 0) continue
                holdToClient?.await()
                event("stream_data", buffer.copyOf(n)) { put("stream_id", id) }
            }
            if (open) event("stream_end") { put("stream_id", id) }
        }

        /** iroh reports another route (`path_changed`). */
        fun route(path: String, network: String?) {
            route = EngineRoute(path, network)
            event("path_changed") { put("stream_id", id); put("path", path); put("network", network); put("rtt_ms", 3) }
        }

        /** The host closes the connection with [code]. */
        fun closeFromHost(code: Long) {
            if (!open) return
            open = false
            toHost.cancel(null)
            toClient.cancel(null)
            event("stream_closed") { put("stream_id", id); put("reason", "peer_closed"); put("code", code) }
        }

        internal suspend fun fromClient(bytes: ByteArray) {
            toHost.writeByteArray(bytes)
            toHost.flush()
        }

        internal fun closedByClient(code: Long) {
            if (!open) return
            open = false
            closedWith = code
            toHost.cancel(null)
            toClient.cancel(null)
            event("stream_closed") { put("stream_id", id); put("reason", "closed") }
        }

        internal suspend fun finishedByClient() {
            toHost.flushAndClose()
        }

        internal fun description(): JsonObjectBuilder.() -> Unit = {
            put("stream_id", id)
            put("alpn", if (peer != null) "local" else "path")
            peer?.let { put("peer", it) }
            put("endpoint_id", dial.endpointId)
            put("dialed", true)
            put("path", route.path)
            put("network", route.network)
            put("rtt_ms", 3)
            tag?.let { put("tag", it) }
        }
    }

    /** A host of this account showed up on this network (its local endpoint). */
    fun peerFound(endpointId: String, name: String, dev: String, addrs: List<String>) =
        event("peer_found") {
            put("endpoint_id", endpointId); put("name", name); put("dev", dev)
            put("addrs", kotlinx.serialization.json.buildJsonArray { addrs.forEach { add(JsonPrimitive(it)) } })
        }

    fun peerLost(endpointId: String) = event("peer_lost") { put("endpoint_id", endpointId) }

    /** Commands received with [method]. */
    fun calls(method: String) = calls.filter { it.first == method }.map { it.second }

    /** The engine is gone (the sidecar exited): its event poll throws from now on. */
    fun die() {
        dead = true
        events.close()
    }

    override suspend fun request(method: String, params: String, blob: ByteArray?): String {
        check(!dead) { "the engine is gone" }
        val p = kotlinx.serialization.json.Json.parseToJsonElement(params).jsonObject
        calls += method to p
        return when (method) {
            "start" -> {
                if (started) return error("ALREADY_STARTED")
                val key = p.text("secret_key")
                if (key != null && key in refusedKeys) return error("INVALID_ARGS", "secret_key must be 32 bytes in base64url")
                val relays = p["relays"]?.jsonArray?.map { it.jsonPrimitive.content }
                if (relays != null && p["no_relays"] != null) return error("INVALID_ARGS", "relays and no_relays together")
                if (relays != null && relays.size > 8) return error("INVALID_ARGS", "at most 8 relays")
                if (relays.orEmpty().any { !it.startsWith("https://") || it in refusedRelays }) return error("INVALID_ARGS", "a relay is an https URL")
                started = true
                ok {
                    put("endpoint_id", endpointId)
                    put("role", p.text("role"))
                    put("port", 51820)
                    if (key == null) put("secret_key", madeKey)
                }
            }
            "shutdown" -> {
                started = false
                certificate = null
                browsing = false
                streams.values.filter { it.open }.forEach { it.closedByClient(0) }
                ok {}
            }
            "dial_path" -> {
                if (!started) return error("NOT_STARTED")
                val dial = Dial(
                    endpointId = p.text("endpoint_id")!!,
                    relayUrl = p.text("relay_url"),
                    directAddrs = p["direct_addrs"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                    tag = p.text("tag"),
                )
                val answer = onDial?.invoke(dial) ?: return error("UNREACHABLE")
                val s = Stream(next++, dial.tag, dial, answer.route)
                s.holdToClient = holdNewStreams
                streams[s.id] = s
                event("stream_opened", null, s.description())
                s.startPump()
                scope.launch { answer.accept(s.hostEnd) }
                holdDialReply?.await()
                ok(s.description())
            }
            "status" -> ok {
                put("started", started)
                val held = certificate?.let { CertificatePayload.of(it) }
                put("local", buildJsonObject {
                    put("configured", held != null)
                    if (held != null) {
                        put("acct", held.acct); put("dev", held.dev); put("sid", held.sid); put("exp", held.exp)
                    }
                })
            }
            "cert_proof" -> {
                if (!started) return error("NOT_STARTED")
                ok { put("public_key", "device-key"); put("role", "client"); put("proof", "proof-for-${p.text("session_id")}") }
            }
            "local_config" -> {
                if (!started) return error("NOT_STARTED")
                val cert = p.text("certificate") ?: return error("INVALID_ARGS")
                refuseCertificate(cert)?.let { return error("CERT_INVALID") }
                val payload = CertificatePayload.of(cert) ?: return error("CERT_INVALID")
                certificate = cert
                revoked = p["revoked"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                ok {
                    put("acct", payload.acct); put("dev", payload.dev); put("sid", payload.sid)
                    put("role", payload.role); put("exp", payload.exp); put("closed", 0)
                }
            }
            "set_revoked" -> {
                revoked = p["revoked"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                ok { put("closed", 0) }
            }
            "local_clear" -> {
                certificate = null
                revoked = emptyList()
                browsing = false
                ok { put("closed", 0) }
            }
            "browse_start" -> {
                if (certificate == null) return error("NOT_CONFIGURED")
                browsing = true
                ok {}
            }
            "browse_stop" -> {
                browsing = false
                ok {}
            }
            "dial_local" -> {
                if (!started) return error("NOT_STARTED")
                if (certificate == null) return error("NOT_CONFIGURED")
                val dial = Dial(
                    endpointId = p.text("endpoint_id")!!,
                    relayUrl = null,
                    directAddrs = p["addrs"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                    tag = p.text("tag"),
                )
                val answer = onDialLocal?.invoke(dial) ?: return error("UNREACHABLE")
                val s = Stream(next++, dial.tag, dial, EngineRoute("direct", "private"), answer.peer)
                streams[s.id] = s
                event("stream_opened", null, s.description())
                s.startPump()
                scope.launch { answer.accept(s.hostEnd) }
                ok(s.description())
            }
            "finish" -> {
                streams[p.id()]?.finishedByClient()
                ok {}
            }
            "close" -> {
                val s = streams[p.id()] ?: return error("NO_STREAM")
                s.closedByClient((p["code"] as? JsonPrimitive)?.longOrNull ?: 0)
                ok {}
            }
            "write" -> {
                val s = streams[p.id()]?.takeIf { it.open } ?: return error("NO_STREAM")
                s.fromClient(blob ?: ByteArray(0))
                ok { put("written", blob?.size ?: 0) }
            }
            else -> ok {}
        }
    }

    override suspend fun nextEvent(timeoutMs: Int): RawEvent? {
        check(!dead) { "the engine is gone" }
        // select takes an element atomically: withTimeoutOrNull around receive() can drop one
        // that arrives as the timeout fires
        return select {
            events.onReceive { it }
            onTimeout(timeoutMs.toLong()) { null }
        }
    }

    override suspend fun write(streamId: Long, data: ByteArray): Long {
        val s = streams[streamId]?.takeIf { it.open } ?: return P2pWire.WRITE_NO_STREAM
        calls += "write" to buildJsonObject { put("stream_id", streamId); put("bytes", data.size) }
        s.fromClient(data)
        return data.size.toLong()
    }

    override fun close() {
        closed = true
    }

    private fun event(type: String, bytes: ByteArray? = null, fields: JsonObjectBuilder.() -> Unit = {}) {
        events.trySend(RawEvent(buildJsonObject { put("type", type); fields() }.toString(), bytes))
    }

    private fun ok(fields: JsonObjectBuilder.() -> Unit) = buildJsonObject { put("ok", true); fields() }.toString()
    private fun error(code: String, message: String = code.lowercase()) =
        buildJsonObject { put("ok", false); put("code", code); put("message", message) }.toString()
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.id() = (this["stream_id"] as? JsonPrimitive)?.longOrNull ?: -1
}

/** A [com.bitlakelab.cavchat.account.SecureStore] in memory. */
class MemoryStore(var value: String? = null) : com.bitlakelab.cavchat.account.SecureStore {
    var clears = 0
    override fun read() = value
    override fun write(value: String) {
        this.value = value
    }
    override fun clear() {
        clears++
        value = null
    }
}
