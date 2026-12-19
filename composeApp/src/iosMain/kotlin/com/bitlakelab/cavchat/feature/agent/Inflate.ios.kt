package com.bitlakelab.cavchat.feature.agent

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.ZLIB_VERSION
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

@OptIn(ExperimentalForeignApi::class)
internal actual fun inflateRaw(data: ByteArray, size: Int): ByteArray? {
    if (size == 0) return ByteArray(0)
    if (data.isEmpty()) return null
    val out = ByteArray(size)
    val ok = memScoped {
        val stream = alloc<z_stream>()
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        data.usePinned { input ->
            out.usePinned { output ->
                stream.next_in = input.addressOf(0).reinterpret()
                stream.avail_in = data.size.convert()
                stream.next_out = output.addressOf(0).reinterpret()
                stream.avail_out = size.convert()
                // negative window bits: raw DEFLATE, as zip stores it
                if (inflateInit2_(stream.ptr, -15, ZLIB_VERSION, sizeOf<z_stream>().convert()) != Z_OK) return@memScoped false
                val r = inflate(stream.ptr, Z_FINISH)
                inflateEnd(stream.ptr)
                r == Z_STREAM_END && stream.total_out.toLong() == size.toLong()
            }
        }
    }
    return out.takeIf { ok }
}
