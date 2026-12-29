package com.bitlakelab.cavchat.feature.workspace

/**
 * Writes a zip archive with its entries stored, not compressed: what an Office file is made of, and
 * a chat's files downloaded together. The same bytes for the same entries (no clock inside).
 */
class ZipWriter {
    private class Entry(val name: ByteArray, val crc: Int, val size: Int, val offset: Int)

    private val out = ByteSink()
    private val entries = mutableListOf<Entry>()

    fun add(name: String, text: String) = add(name, text.encodeToByteArray())

    fun add(name: String, bytes: ByteArray) {
        val e = Entry(name.encodeToByteArray(), Crc32.of(bytes), bytes.size, out.size)
        entries += e
        out.int(0x04034b50)
        header(e)
        out.short(0) // extra field
        out.bytes(e.name)
        out.bytes(bytes)
    }

    /** What the local header and the directory share: version, flags (UTF-8 names), method, time, sizes. */
    private fun header(e: Entry) {
        out.short(20)
        out.short(0x0800)
        out.short(0)
        out.short(0)
        out.short(DATE_1980)
        out.int(e.crc)
        out.int(e.size)
        out.int(e.size)
        out.short(e.name.size)
    }

    fun finish(): ByteArray {
        val start = out.size
        for (e in entries) {
            out.int(0x02014b50)
            out.short(20)
            header(e)
            out.short(0) // extra
            out.short(0) // comment
            out.short(0) // disk
            out.short(0) // internal attributes
            out.int(0) // external attributes
            out.int(e.offset)
            out.bytes(e.name)
        }
        val size = out.size - start
        out.int(0x06054b50)
        out.short(0)
        out.short(0)
        out.short(entries.size)
        out.short(entries.size)
        out.int(size)
        out.int(start)
        out.short(0)
        return out.toByteArray()
    }

    private companion object {
        /** 1980-01-01, the format's first day. */
        const val DATE_1980 = 0x21
    }
}

internal object Crc32 {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun of(bytes: ByteArray): Int {
        var c = -1
        for (b in bytes) c = table[(c xor b.toInt()) and 0xff] xor (c ushr 8)
        return c.inv()
    }
}

/** A growing byte array; numbers go in little-endian. */
internal class ByteSink {
    private var data = ByteArray(4096)
    var size = 0
        private set

    private fun room(n: Int) {
        if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n))
    }

    fun bytes(b: ByteArray) {
        room(b.size)
        b.copyInto(data, size)
        size += b.size
    }

    fun ascii(s: String) = bytes(s.encodeToByteArray())

    fun short(v: Int) {
        room(2)
        data[size++] = v.toByte()
        data[size++] = (v shr 8).toByte()
    }

    fun int(v: Int) {
        short(v)
        short(v ushr 16)
    }

    fun toByteArray(): ByteArray = data.copyOf(size)
}

/** Text as XML takes it: the five marks escaped, and the characters XML 1.0 forbids left out. */
internal fun xml(s: String): String = buildString(s.length + 16) {
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '"' -> append("&quot;")
            c == '\'' -> append("&apos;")
            c.isHighSurrogate() -> if (i + 1 < s.length && s[i + 1].isLowSurrogate()) { append(c).append(s[i + 1]); i++ }
            c.isLowSurrogate() || c == '\uFFFE' || c == '\uFFFF' -> Unit
            c < ' ' && c != '\n' && c != '\t' -> Unit
            else -> append(c)
        }
        i++
    }
}
