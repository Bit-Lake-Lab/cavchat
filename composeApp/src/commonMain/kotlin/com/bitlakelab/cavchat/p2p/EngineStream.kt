package com.bitlakelab.cavchat.p2p

import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeByteArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Where a stream's QUIC connection runs now (ENGINE_API.md "Path reporting"): [path] is `direct`
 * (an IP path), `relay` (through an iroh relay) or `none`; [network] is `private` or `public` on a
 * direct path, null otherwise.
 */
data class EngineRoute(val path: String, val network: String?, val rttMs: Long? = null) {
    /** An IP path, not through an iroh relay: the only kind the iroh path carries traffic on (DIRECT.md §4.3). */
    val direct: Boolean get() = path == DIRECT

    /** A direct path to an address of this network (the private ranges), not across the internet. */
    val private: Boolean get() = direct && network == PRIVATE

    companion object {
        const val DIRECT = "direct"
        const val PRIVATE = "private"

        fun of(o: JsonObject) = EngineRoute(
            path = o.str("path") ?: "none",
            network = o.str("network"),
            rttMs = (o["rtt_ms"] as? JsonPrimitive)?.longOrNull,
        )
    }
}

/** How a stream ended: the engine's `reason` (`peer_closed`, `lost`, `shutdown` …) and the peer's close code. */
data class StreamEnd(val reason: String, val code: Long?)

/** What a stream needs from its engine. */
internal interface StreamSink {
    /** Bytes written, or a negative `WRITE_*` code. */
    suspend fun write(streamId: Long, data: ByteArray): Long

    /** Ends this direction after the queued writes. */
    suspend fun finish(streamId: Long)

    /** Closes the stream's connection with [code], without waiting. */
    fun close(streamId: Long, code: Long)
}

/**
 * One engine stream as two byte channels: [input] gets the peer's bytes in order and ends when the
 * peer finishes or the stream closes; what is written and flushed to [output] goes to the engine in
 * writes of at most [WRITE_CHUNK] bytes, one at a time (the engine's own back-pressure holds the
 * writer). [route] follows `path_changed`; [ended] completes once, when the stream is gone.
 *
 * The protocol on top (preamble, frames) is the caller's: the engine never looks inside.
 */
class EngineStream internal constructor(
    val id: Long,
    description: JsonObject,
    private val sink: StreamSink,
    scope: CoroutineScope,
) {
    /** The peer's endpoint id: the dialed endpoint on the path ALPN, the peer's local endpoint on `local`. */
    val endpointId: String? = description.str("endpoint_id")

    /** `path` (DIRECT.md §4) or `local` (§5). */
    val alpn: String? = description.str("alpn")

    /** On a local stream: the peer's verified certificate fields (`acct`, `dev`, `sid`, `role`, `exp`). */
    val peer: JsonObject? = description["peer"] as? JsonObject

    private val _route = MutableStateFlow(EngineRoute.of(description))
    val route: StateFlow<EngineRoute> = _route.asStateFlow()

    val ended = CompletableDeferred<StreamEnd>()

    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val streamScope = CoroutineScope(scope.coroutineContext + job)
    private val chunks = Channel<ByteArray>(INCOMING_CHUNKS)
    private val inbound = ByteChannel()
    private val outbound = ByteChannel()

    val input: ByteReadChannel get() = inbound
    val output: ByteWriteChannel get() = outbound

    init {
        streamScope.launch {
            try {
                for (chunk in chunks) {
                    inbound.writeByteArray(chunk)
                    inbound.flush()
                }
                inbound.flushAndClose()
            } catch (e: CancellationException) {
                inbound.cancel(null)
                throw e
            } catch (e: Exception) {
                inbound.cancel(e)
            }
        }
        streamScope.launch {
            val buffer = ByteArray(WRITE_CHUNK)
            try {
                while (true) {
                    val n = outbound.readAvailable(buffer, 0, buffer.size)
                    if (n < 0) break
                    if (n == 0) continue
                    if (sink.write(id, buffer.copyOf(n)) < 0) {
                        lost()
                        return@launch
                    }
                }
                // the writer closed its side: this direction ends after what was written
                if (!ended.isCompleted) sink.finish(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                lost()
            }
        }
    }

    /** Bytes the engine delivered (`stream_data`); waits while [INCOMING_CHUNKS] are unread. */
    internal suspend fun deliver(bytes: ByteArray) {
        runCatching { chunks.send(bytes) }
    }

    internal fun routeChanged(route: EngineRoute) {
        _route.value = route
    }

    /** The peer finished its direction (`stream_end`): [input] ends after what arrived. */
    internal fun peerFinished() {
        chunks.close()
    }

    /** The engine closed the stream (`stream_closed`): what arrived is still read, then [input] ends. */
    internal fun closedByEngine(end: StreamEnd) {
        if (!ended.complete(end)) return
        chunks.close()
        outbound.cancel(null)
    }

    private fun lost() {
        if (ended.complete(StreamEnd("lost", null))) sink.close(id, 0)
        shut()
    }

    /** Closes the stream at once (the peer sees `peer_closed` with [code]); safe to call more than once. */
    fun close(code: Long = 0) {
        if (ended.complete(StreamEnd("closed", code))) sink.close(id, code)
        shut()
    }

    private fun shut() {
        chunks.cancel()
        inbound.cancel(null)
        outbound.cancel(null)
        job.cancel()
    }

    override fun toString(): String = "EngineStream($id, $alpn)"

    companion object {
        /** `stream_data` events (≤ 64 KiB each) waiting for the reader before the event pump waits too. */
        const val INCOMING_CHUNKS = 64

        /** The largest write handed to the engine at once. */
        const val WRITE_CHUNK = 256 * 1024
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
