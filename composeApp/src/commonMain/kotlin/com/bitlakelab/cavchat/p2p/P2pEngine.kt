package com.bitlakelab.cavchat.p2p

import com.bitlakelab.cavchat.account.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.random.Random

/**
 * The app's one cavchat-p2p engine (cavchat-p2p docs/ENGINE_API.md), as a client: started on first
 * use, with this device's key (DIRECT.md §5.1) from [deviceKey] — made by the engine on the first
 * start and kept there — and stopped on sign-out, when the key is forgotten too.
 *
 * Commands go through the platform's [P2pBackend]; one coroutine polls its events and hands
 * stream events to their [EngineStream]s and the others to [control]. A backend that dies (the
 * sidecar exits) closes every stream, and the next [start] opens a new one.
 */
class P2pEngine(
    private val backends: P2pBackendFactory,
    private val deviceKey: SecureStore,
    private val scope: CoroutineScope,
    private val pumpDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private class Running(val backend: P2pBackend, val endpointId: String, val pump: Job)

    private val lifecycle = Mutex()
    @Volatile private var running: Running? = null

    // Streams by id, and dials waiting for theirs (by tag); guarded by [table].
    private val table = Mutex()
    private val streams = HashMap<Long, EngineStream>()
    private val waitingTags = HashSet<String>()
    private val openedByTag = HashMap<String, EngineStream>()

    private val _control = MutableSharedFlow<JsonObject>(extraBufferCapacity = CONTROL_BUFFER)

    /** Control events (`peer_found`, `peer_lost`, `rejected`, `error` …), as the engine sends them. */
    val control: SharedFlow<JsonObject> = _control.asSharedFlow()

    /** The path endpoint's id (this device's key) while the engine runs. */
    val endpointId: String? get() = running?.endpointId

    val isRunning: Boolean get() = running != null

    /**
     * Starts the engine if it does not run (with [relays], the relay's `iroh_relays`; empty means
     * iroh's defaults) and returns its endpoint id, or null when this build has no engine or it
     * cannot start. An engine already running keeps its relays.
     */
    suspend fun start(relays: List<String> = emptyList()): String? = lifecycle.withLock {
        running?.let { return@withLock it.endpointId }
        val backend = runCatching { backends.open() }.getOrNull() ?: return@withLock null
        try {
            val id = startOn(backend, relays.take(MAX_RELAYS))
            val pump = scope.launch(pumpDispatcher) { pump(backend) }
            running = Running(backend, id, pump)
            id
        } catch (e: CancellationException) {
            backend.close()
            throw e
        } catch (_: Exception) {
            backend.close()
            null
        }
    }

    /**
     * The key store is best effort: one that cannot be read or written (a Keychain without its
     * entitlement) leaves the engine running with a key for this run only.
     */
    private suspend fun startOn(backend: P2pBackend, relays: List<String>): String {
        val stored = runCatching { deviceKey.read() }.getOrNull()?.takeIf { it.isNotBlank() }
        fun params(key: String?) = buildJsonObject {
            put("role", ROLE_CLIENT)
            key?.let { put("secret_key", it) }
            if (relays.isNotEmpty()) put("relays", buildJsonArray { relays.forEach { add(JsonPrimitive(it)) } })
        }
        val reply = try {
            requestOn(backend, "start", params(stored))
        } catch (e: P2pException) {
            // a key the engine does not take (corrupt, or from another format): make a new one
            if (stored == null || e.code != "INVALID_ARGS") throw e
            runCatching { deviceKey.clear() }
            requestOn(backend, "start", params(null))
        }
        reply.str("secret_key")?.let { key -> runCatching { deviceKey.write(key) } }
        return reply.str("endpoint_id") ?: throw P2pException("INTERNAL", "start gave no endpoint id")
    }

    /**
     * Stops the engine (every stream closes, peers see code 5). With [forgetKey] (sign-out) this
     * device's key is deleted too, so the next start makes a new identity.
     */
    suspend fun stop(forgetKey: Boolean) = lifecycle.withLock {
        val r = running
        running = null
        if (r != null) {
            withTimeoutOrNull(SHUTDOWN_WAIT) { runCatching { requestOn(r.backend, "shutdown", EMPTY) } }
            r.pump.cancel()
            r.backend.close()
            closeAll(StreamEnd("shutdown", null))
        }
        if (forgetKey) runCatching { deviceKey.clear() }
    }

    /** Runs a command on the running engine; throws [P2pException] for an error reply or when it is not running. */
    suspend fun call(method: String, params: JsonObject = EMPTY, blob: ByteArray? = null): JsonObject {
        val r = running ?: throw P2pException("NOT_STARTED", "the engine is not running")
        return requestOn(r.backend, method, params, blob)
    }

    /**
     * Dials a host's path endpoint (DIRECT.md §4.3 step 1) with the offer's hints and returns the
     * stream once the connection is up. Write the preamble right away: the host's QUIC opens the
     * stream only on the first bytes. Throws [P2pException] (`UNREACHABLE`, `TIMEOUT`, `LIMIT` …).
     */
    suspend fun dialPath(endpointId: String, relayUrl: String?, directAddrs: List<String>, timeoutMs: Long): EngineStream =
        dial("dial_path") {
            put("endpoint_id", endpointId)
            relayUrl?.let { put("relay_url", it) }
            if (directAddrs.isNotEmpty()) put("direct_addrs", buildJsonArray { directAddrs.take(MAX_DIRECT_ADDRS).forEach { add(JsonPrimitive(it)) } })
            put("timeout_ms", timeoutMs)
        }

    /**
     * Opens a local session (DIRECT.md §5.4) with a host found on this network: [endpointId] is
     * its local endpoint id and [addrs] its private addresses, both from `peer_found`. The stream
     * comes back after both certificates were checked, with the host's in [EngineStream.peer].
     * Throws [P2pException] (`NOT_CONFIGURED`, `CERT_INVALID`, `UNREACHABLE`, `TIMEOUT` …).
     */
    suspend fun dialLocal(endpointId: String, addrs: List<String>, timeoutMs: Long): EngineStream =
        dial("dial_local") {
            put("endpoint_id", endpointId)
            put("addrs", buildJsonArray { addrs.take(MAX_DIRECT_ADDRS).forEach { add(JsonPrimitive(it)) } })
            put("timeout_ms", timeoutMs)
        }

    /**
     * A dial: the stream it returns is handed over exactly once; one the engine opens for a dial
     * that failed or was cancelled meanwhile is closed, whichever of reply and `stream_opened`
     * comes first.
     */
    private suspend fun dial(method: String, params: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): EngineStream {
        val tag = newTag()
        table.withLock { waitingTags += tag }
        var handed: EngineStream? = null
        try {
            val reply = call(method, buildJsonObject { params(); put("tag", tag) })
            val id = (reply["stream_id"] as? JsonPrimitive)?.longOrNull ?: throw P2pException("INTERNAL", "$method gave no stream id")
            val s = table.withLock { streams.getOrPut(id) { EngineStream(id, reply, sink, scope) } }
            handed = s
            return s
        } finally {
            val orphan = table.withLock {
                waitingTags -= tag
                openedByTag.remove(tag)?.takeIf { it !== handed }
            }
            orphan?.close()
        }
    }

    private suspend fun requestOn(backend: P2pBackend, method: String, params: JsonObject, blob: ByteArray? = null): JsonObject {
        val text = backend.request(method, params.toString(), blob)
        val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw P2pException("INTERNAL", "a reply that is not JSON")
        if ((o["ok"] as? JsonPrimitive)?.booleanOrNull != true) {
            throw P2pException(o.str("code") ?: "INTERNAL", o.str("message").orEmpty(), o.str("reason"))
        }
        return o
    }

    // -----------------------------------------------------------------------------------------
    // Events
    // -----------------------------------------------------------------------------------------

    private suspend fun pump(backend: P2pBackend) {
        try {
            while (currentCoroutineContext().isActive) {
                val event = backend.nextEvent(POLL_MS) ?: continue
                dispatch(event)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            gone(backend)
        }
    }

    private suspend fun dispatch(event: RawEvent) {
        val o = runCatching { Json.parseToJsonElement(event.json).jsonObject }.getOrNull() ?: return
        val id = (o["stream_id"] as? JsonPrimitive)?.longOrNull
        when (o.str("type")) {
            "stream_opened" -> opened(id ?: return, o)
            "stream_data" -> {
                val bytes = event.bytes ?: o.str("data")?.let { runCatching { Base64.decode(it) }.getOrNull() } ?: return
                stream(id)?.deliver(bytes)
            }
            "path_changed" -> stream(id)?.routeChanged(EngineRoute.of(o))
            "stream_end" -> stream(id)?.peerFinished()
            "stream_closed" -> {
                val s = table.withLock { id?.let { streams.remove(it) } } ?: return
                s.closedByEngine(StreamEnd(o.str("reason") ?: "lost", (o["code"] as? JsonPrimitive)?.longOrNull))
            }
            else -> _control.tryEmit(o)
        }
    }

    private suspend fun stream(id: Long?): EngineStream? = id?.let { table.withLock { streams[it] } }

    /** A stream's first event: kept for the dial waiting on its tag, closed when nobody waits. */
    private suspend fun opened(id: Long, o: JsonObject) {
        val unclaimed = table.withLock {
            val existing = streams[id]
            if (existing != null) {
                existing.routeChanged(EngineRoute.of(o))
                return@withLock false
            }
            val tag = o.str("tag")
            if (tag == null || tag !in waitingTags) return@withLock true
            val s = EngineStream(id, o, sink, scope)
            streams[id] = s
            openedByTag[tag] = s
            false
        }
        if (unclaimed) sink.close(id, 0)
    }

    /** The backend died: every stream is lost, and the next [start] opens a new engine. */
    private suspend fun gone(backend: P2pBackend) {
        val r = running
        if (r?.backend === backend) running = null
        runCatching { backend.close() }
        closeAll(StreamEnd("lost", null))
    }

    private suspend fun closeAll(end: StreamEnd) {
        val all = table.withLock {
            val list = streams.values.toList()
            streams.clear()
            openedByTag.clear()
            list
        }
        all.forEach { it.closedByEngine(end) }
    }

    private val sink = object : StreamSink {
        override suspend fun write(streamId: Long, data: ByteArray): Long {
            val r = running ?: return P2pWire.WRITE_CLOSED
            return r.backend.write(streamId, data)
        }

        override suspend fun finish(streamId: Long) {
            runCatching { call("finish", buildJsonObject { put("stream_id", streamId) }) }
        }

        override fun close(streamId: Long, code: Long) {
            scope.launch {
                table.withLock { streams.remove(streamId) }
                runCatching { call("close", buildJsonObject { put("stream_id", streamId); put("code", code) }) }
            }
        }
    }

    private fun newTag(): String = Random.nextBytes(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    companion object {
        const val ROLE_CLIENT = "client"

        /** How long one event poll blocks in the engine. */
        const val POLL_MS = 250

        const val SHUTDOWN_WAIT = 5_000L
        const val MAX_RELAYS = 8
        const val MAX_DIRECT_ADDRS = 16
        private const val CONTROL_BUFFER = 64
        private val EMPTY = JsonObject(emptyMap())
    }
}
