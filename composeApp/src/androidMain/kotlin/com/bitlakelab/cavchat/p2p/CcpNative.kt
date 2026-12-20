package com.bitlakelab.cavchat.p2p

/**
 * The engine's JNI surface (cavchat-p2p docs/ENGINE_API.md "JNI"), exported by `libccp_ffi.so`
 * under exactly this class name: do not rename or move it. Handles are registry ids, not
 * pointers; every call but [create] and [destroy] blocks, so call from background threads.
 */
object CcpNative {
    init {
        System.loadLibrary("ccp_ffi")
    }

    /** A new engine, or 0 when its runtime could not start. */
    @JvmStatic external fun create(): Long

    /** Shuts the engine down (≤ 5 s); safe while another thread waits in [nextEvent]. */
    @JvmStatic external fun destroy(h: Long)

    /** Always a JSON reply. */
    @JvmStatic external fun request(h: Long, method: String, json: String, blob: ByteArray?): String

    /** u32 big-endian JSON length + UTF-8 JSON + the event's bytes; null when no event arrived. */
    @JvmStatic external fun nextEvent(h: Long, timeoutMs: Int): ByteArray?

    /** Bytes written, or a negative `CCP_WRITE_*` code. */
    @JvmStatic external fun write(h: Long, streamId: Long, data: ByteArray): Long
}
