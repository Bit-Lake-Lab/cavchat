package com.bitlakelab.cavchat.p2p

import cnames.structs.CcpEngine
import com.bitlakelab.cavchat.p2p.ccp.ccp_engine_free
import com.bitlakelab.cavchat.p2p.ccp.ccp_engine_new
import com.bitlakelab.cavchat.p2p.ccp.ccp_free_bytes
import com.bitlakelab.cavchat.p2p.ccp.ccp_free_string
import com.bitlakelab.cavchat.p2p.ccp.ccp_next_event
import com.bitlakelab.cavchat.p2p.ccp.ccp_request
import com.bitlakelab.cavchat.p2p.ccp.ccp_write
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.posix.size_tVar

/**
 * The engine in this process through its C ABI (`libccp_ffi.a`, linked into the app; only the
 * `ccp_*` symbols are global, so it sits beside the other Rust static library). Every call blocks,
 * so each runs on [Dispatchers.IO].
 */
class NativeBackend private constructor(private val engine: CPointer<CcpEngine>) : P2pBackend {
    override suspend fun request(method: String, params: String, blob: ByteArray?): String = withContext(Dispatchers.IO) {
        val reply = if (blob != null && blob.isNotEmpty()) {
            blob.usePinned { ccp_request(engine, method, params, it.addressOf(0).reinterpret(), blob.size.toULong()) }
        } else {
            ccp_request(engine, method, params, null, 0u)
        } ?: return@withContext """{"ok":false,"code":"INTERNAL","message":"no reply"}"""
        try {
            reply.toKString()
        } finally {
            ccp_free_string(reply)
        }
    }

    override suspend fun nextEvent(timeoutMs: Int): RawEvent? = withContext(Dispatchers.IO) {
        memScoped {
            val blob = alloc<CPointerVar<UByteVar>>()
            val len = alloc<size_tVar>()
            val json = ccp_next_event(engine, timeoutMs.toUInt(), blob.ptr, len.ptr) ?: return@memScoped null
            val text = try {
                json.toKString()
            } finally {
                ccp_free_string(json)
            }
            val bytesPtr = blob.value
            val bytes = if (bytesPtr != null) {
                val n = len.value.toLong()
                try {
                    bytesPtr.readBytes(n.toInt())
                } finally {
                    ccp_free_bytes(bytesPtr, len.value)
                }
            } else {
                null
            }
            RawEvent(text, bytes)
        }
    }

    override suspend fun write(streamId: Long, data: ByteArray): Long = withContext(Dispatchers.IO) {
        if (data.isEmpty()) return@withContext 0L
        data.usePinned { ccp_write(engine, streamId.toULong(), it.addressOf(0).reinterpret(), data.size.toULong()) }
    }

    /** Frees the engine off the caller's thread (its shutdown takes up to 5 s; safe beside a waiting poll). */
    override fun close() {
        CoroutineScope(Dispatchers.IO).launch { ccp_engine_free(engine) }
    }

    companion object {
        /** Opens an engine, or null when its runtime cannot start. */
        val factory = P2pBackendFactory { ccp_engine_new()?.let(::NativeBackend) }
    }
}
