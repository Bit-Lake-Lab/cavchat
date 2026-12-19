package com.bitlakelab.cavchat.feature.agent

/**
 * Reads a skill packed as a zip (how skills are shared): its files by path. Stored and deflated
 * entries only, no zip64; folders, `__MACOSX` and hidden files are left out.
 */
object SkillArchive {
    const val MAX_ENTRIES = 500
    const val MAX_BYTES = 20 * 1024 * 1024

    class Invalid(message: String) : Exception(message)

    fun unzip(zip: ByteArray): Map<String, ByteArray> {
        val end = endOfDirectory(zip) ?: throw Invalid("it is not a zip file")
        val count = u16(zip, end + 10)
        var at = u32(zip, end + 16).toInt()
        if (count > MAX_ENTRIES) throw Invalid("it has more than $MAX_ENTRIES files")
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        repeat(count) {
            if (at < 0 || at + 46 > zip.size || u32(zip, at) != 0x02014b50L) throw Invalid("its directory is damaged")
            val method = u16(zip, at + 10)
            val packed = u32(zip, at + 20)
            val size = u32(zip, at + 24)
            val nameLen = u16(zip, at + 28)
            val extraLen = u16(zip, at + 30)
            val commentLen = u16(zip, at + 32)
            val local = u32(zip, at + 42).toInt()
            if (at + 46 + nameLen > zip.size) throw Invalid("its directory is damaged")
            val name = zip.decodeToString(at + 46, at + 46 + nameLen)
            at += 46 + nameLen + extraLen + commentLen
            if (name.endsWith("/") || name.startsWith("__MACOSX/") || name.split('/').any { it.startsWith(".") }) return@repeat
            total += size
            if (total > MAX_BYTES || packed > MAX_BYTES) throw Invalid("it holds more than ${MAX_BYTES / (1024 * 1024)} MB")
            if (local < 0 || local + 30 > zip.size || u32(zip, local) != 0x04034b50L) throw Invalid("\u201C$name\u201D is damaged")
            val data = local + 30 + u16(zip, local + 26) + u16(zip, local + 28)
            if (data < 0 || data + packed > zip.size) throw Invalid("\u201C$name\u201D is cut short")
            val raw = zip.copyOfRange(data, data + packed.toInt())
            out[name] = when (method) {
                0 -> raw
                8 -> inflateRaw(raw, size.toInt()) ?: throw Invalid("\u201C$name\u201D could not be unpacked")
                else -> throw Invalid("\u201C$name\u201D is packed in a way this app does not read (method $method)")
            }
        }
        return out
    }

    /** The end-of-directory record: the last 0x06054b50, within the 64 KiB a comment may take. */
    private fun endOfDirectory(zip: ByteArray): Int? {
        if (zip.size < 22) return null
        val stop = maxOf(0, zip.size - 22 - 65_535)
        for (i in zip.size - 22 downTo stop) if (u32(zip, i) == 0x06054b50L) return i
        return null
    }

    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, i: Int) = (u16(b, i).toLong()) or (u16(b, i + 2).toLong() shl 16)
}

/** Raw DEFLATE (no zlib header) of [data] into exactly [size] bytes; null when it is not valid. */
internal expect fun inflateRaw(data: ByteArray, size: Int): ByteArray?
