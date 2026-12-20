package com.bitlakelab.cavchat.p2p

/**
 * How this platform reaches the cavchat-p2p engine (cavchat-p2p docs/ENGINE_API.md): the strategy
 * behind [P2pEngine]. The desktop app runs the `cavchat-p2p` sidecar (JSON lines on stdio),
 * Android calls it through JNI (`CcpNative`) and iOS through its C ABI (`ccp.h`). All three take
 * the same JSON commands and give the same JSON events; one backend is one engine.
 *
 * Calls may block the calling thread inside the engine: implementations run them off the caller's
 * thread (an IO dispatcher), so callers can treat them as ordinary suspending calls.
 */
interface P2pBackend {
    /** Runs [method] with [params] (a JSON object) and returns the reply's JSON; [blob] carries `write`'s bytes. */
    suspend fun request(method: String, params: String, blob: ByteArray? = null): String

    /** The next event, or null when none came within [timeoutMs]; throws once the engine is gone. */
    suspend fun nextEvent(timeoutMs: Int): RawEvent?

    /** Writes [data] on stream [streamId]: the bytes written, or a negative [P2pWire] `WRITE_*` code. */
    suspend fun write(streamId: Long, data: ByteArray): Long

    /** Frees the engine (its streams close, its peers see code 5); safe while another call waits. */
    fun close()
}

/** One event as the engine gives it: its JSON, and for `stream_data` its bytes. */
class RawEvent(val json: String, val bytes: ByteArray? = null)

/** Opens a backend; null when this build or platform carries no engine. */
fun interface P2pBackendFactory {
    fun open(): P2pBackend?
}

/** The engine's wire details shared by the backends. */
object P2pWire {
    /** `ccp_write` / `CcpNative.write` results below zero. */
    const val WRITE_NO_STREAM = -1L
    const val WRITE_CLOSED = -2L
    const val WRITE_TOO_LARGE = -3L
    const val WRITE_INVALID = -4L
    const val WRITE_INTERNAL = -5L

    /** The most bytes one `write` takes. */
    const val MAX_WRITE = 2 * 1024 * 1024

    /**
     * `CcpNative.nextEvent`'s framing: `u32 big-endian JSON length || UTF-8 JSON || the event's
     * bytes` (the bytes only for `stream_data`).
     */
    fun decodeFramedEvent(frame: ByteArray): RawEvent {
        require(frame.size >= 4) { "event shorter than its length" }
        val length = ((frame[0].toInt() and 0xff) shl 24) or ((frame[1].toInt() and 0xff) shl 16) or
            ((frame[2].toInt() and 0xff) shl 8) or (frame[3].toInt() and 0xff)
        require(length >= 0 && 4 + length <= frame.size) { "event length out of range" }
        val json = frame.decodeToString(4, 4 + length)
        val bytes = if (frame.size > 4 + length) frame.copyOfRange(4 + length, frame.size) else null
        return RawEvent(json, bytes)
    }
}

/** The engine refused a command: its error [code] (`UNREACHABLE`, `CERT_INVALID` …) and, for certificates, [reason]. */
class P2pException(val code: String, message: String, val reason: String? = null) : Exception("$code: $message")
