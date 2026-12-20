package com.bitlakelab.cavchat.p2p

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

/** The engine in this process through [CcpNative] (`libccp_ffi.so` in the APK's native libraries). */
class JniBackend private constructor(private val handle: Long) : P2pBackend {
    override suspend fun request(method: String, params: String, blob: ByteArray?): String =
        withContext(Dispatchers.IO) { CcpNative.request(handle, method, params, blob) }

    override suspend fun nextEvent(timeoutMs: Int): RawEvent? =
        withContext(Dispatchers.IO) { CcpNative.nextEvent(handle, timeoutMs)?.let(P2pWire::decodeFramedEvent) }

    override suspend fun write(streamId: Long, data: ByteArray): Long =
        withContext(Dispatchers.IO) { CcpNative.write(handle, streamId, data) }

    /** Frees the engine off the caller's thread (its shutdown takes up to 5 s). */
    override fun close() {
        thread(name = "cavchat-p2p-free", isDaemon = true) { CcpNative.destroy(handle) }
    }

    companion object {
        /** Opens an engine, or null when the library is missing or its runtime cannot start. */
        val factory = P2pBackendFactory {
            val h = runCatching { CcpNative.create() }.getOrElse { return@P2pBackendFactory null }
            if (h == 0L) null else JniBackend(h)
        }
    }
}
