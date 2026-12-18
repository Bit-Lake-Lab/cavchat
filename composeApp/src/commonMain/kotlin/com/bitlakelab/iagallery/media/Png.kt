package com.bitlakelab.iagallery.media

/**
 * A PNG writer for RGBA pixels (stored, uncompressed deflate blocks): enough to hand pixels made
 * in common code to the image decoder, and to save cutouts with their transparency.
 */
object Png {
    /** [argb]: one pixel an Int, 0xAARRGGBB, row by row. */
    fun encode(argb: IntArray, width: Int, height: Int): ByteArray {
        require(argb.size >= width * height)
        val raw = ByteArray((width * 4 + 1) * height)
        var o = 0
        for (y in 0 until height) {
            raw[o++] = 0 // no filter
            for (x in 0 until width) {
                val p = argb[y * width + x]
                raw[o++] = (p shr 16).toByte()
                raw[o++] = (p shr 8).toByte()
                raw[o++] = p.toByte()
                raw[o++] = (p ushr 24).toByte()
            }
        }
        val out = Bytes()
        out.add(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        val ihdr = Bytes().apply { int(width); int(height); add(byteArrayOf(8, 6, 0, 0, 0)) }.bytes()
        chunk(out, "IHDR", ihdr)
        chunk(out, "IDAT", zlibStored(raw))
        chunk(out, "IEND", ByteArray(0))
        return out.bytes()
    }

    private fun zlibStored(data: ByteArray): ByteArray {
        val out = Bytes()
        out.add(byteArrayOf(0x78, 0x01))
        var pos = 0
        do {
            val len = minOf(65535, data.size - pos)
            val last = pos + len >= data.size
            out.add(byteArrayOf(if (last) 1 else 0, len.toByte(), (len shr 8).toByte(), len.inv().toByte(), (len.inv() shr 8).toByte()))
            out.add(data, pos, len)
            pos += len
        } while (!last)
        out.int(adler32(data))
        return out.bytes()
    }

    private fun chunk(out: Bytes, type: String, data: ByteArray) {
        val t = type.encodeToByteArray()
        out.int(data.size)
        out.add(t)
        out.add(data)
        out.int(crc32(t, data))
    }

    private val crcTable = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (0xEDB88320.toInt() xor (c ushr 1)) else c ushr 1 }
        c
    }

    fun crc32(vararg parts: ByteArray): Int {
        var c = -1
        for (p in parts) for (b in p) c = crcTable[(c xor b.toInt()) and 0xff] xor (c ushr 8)
        return c.inv()
    }

    fun adler32(data: ByteArray): Int {
        var a = 1
        var b = 0
        for (x in data) {
            a = (a + (x.toInt() and 0xff)) % 65521
            b = (b + a) % 65521
        }
        return (b shl 16) or a
    }

    private class Bytes {
        private var buf = ByteArray(1024)
        private var size = 0
        private fun room(n: Int) {
            if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n))
        }
        fun add(b: ByteArray, from: Int = 0, len: Int = b.size) {
            room(len); b.copyInto(buf, size, from, from + len); size += len
        }
        fun int(v: Int) = add(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
        fun bytes() = buf.copyOf(size)
    }
}
