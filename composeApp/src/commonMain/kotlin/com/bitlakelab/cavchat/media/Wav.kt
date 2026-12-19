package com.bitlakelab.cavchat.media

/** WAV (RIFF, PCM 16-bit) encoding and the little parsing the app needs. */
object Wav {
    fun encodePcm16(samples: ShortArray, sampleRate: Int, channels: Int = 1): ByteArray {
        val dataBytes = samples.size * 2
        val out = ByteArray(44 + dataBytes)
        fun putStr(at: Int, s: String) = s.forEachIndexed { i, c -> out[at + i] = c.code.toByte() }
        fun putInt(at: Int, v: Int) { for (i in 0..3) out[at + i] = (v shr (8 * i)).toByte() }
        fun putShort(at: Int, v: Int) { out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte() }
        putStr(0, "RIFF"); putInt(4, 36 + dataBytes); putStr(8, "WAVE")
        putStr(12, "fmt "); putInt(16, 16); putShort(20, 1); putShort(22, channels)
        putInt(24, sampleRate); putInt(28, sampleRate * channels * 2); putShort(32, channels * 2); putShort(34, 16)
        putStr(36, "data"); putInt(40, dataBytes)
        var o = 44
        for (s in samples) { out[o++] = s.toInt().toByte(); out[o++] = (s.toInt() shr 8).toByte() }
        return out
    }

    /** Wraps raw little-endian PCM16 bytes in a WAV header. */
    fun wrapPcm16(pcm: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray {
        val shorts = ShortArray(pcm.size / 2) { i ->
            ((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
        }
        return encodePcm16(shorts, sampleRate, channels)
    }

    data class Info(val sampleRate: Int, val channels: Int, val bitsPerSample: Int, val dataBytes: Int) {
        val durationMs: Long
            get() = if (sampleRate == 0 || channels == 0 || bitsPerSample == 0) 0
            else dataBytes * 1000L / (sampleRate.toLong() * channels * (bitsPerSample / 8))
    }

    fun info(wav: ByteArray): Info? {
        if (wav.size < 12 || wav.decodeToString(0, 4) != "RIFF" || wav.decodeToString(8, 12) != "WAVE") return null
        fun int(at: Int) = (wav[at].toInt() and 0xff) or ((wav[at + 1].toInt() and 0xff) shl 8) or
            ((wav[at + 2].toInt() and 0xff) shl 16) or ((wav[at + 3].toInt() and 0xff) shl 24)
        fun short(at: Int) = (wav[at].toInt() and 0xff) or ((wav[at + 1].toInt() and 0xff) shl 8)
        var p = 12
        var rate = 0; var ch = 0; var bits = 0
        while (p + 8 <= wav.size) {
            val id = wav.decodeToString(p, p + 4)
            val len = int(p + 4)
            if (id == "fmt " && p + 24 <= wav.size) {
                ch = short(p + 10); rate = int(p + 12); bits = short(p + 22)
            } else if (id == "data") {
                return Info(rate, ch, bits, minOf(len, wav.size - p - 8))
            }
            p += 8 + len + (len and 1)
        }
        return null
    }

    /**
     * [wav] (16-bit PCM, any header: extensible format, padding chunks) as a plain 44-byte-header
     * WAV of its first [maxMs]; null when it is not 16-bit PCM or holds no samples.
     */
    fun plainPcm16(wav: ByteArray, maxMs: Long): ByteArray? {
        val i = info(wav) ?: return null
        if (i.bitsPerSample != 16 || i.channels <= 0 || i.sampleRate <= 0 || i.dataBytes <= 0) return null
        val frame = 2 * i.channels
        val start = dataStart(wav) ?: return null
        val keep = minOf(i.dataBytes.toLong(), maxMs * i.sampleRate / 1000 * frame).toInt() / frame * frame
        if (keep <= 0) return null
        return wrapPcm16(wav.copyOfRange(start, start + keep), i.sampleRate, i.channels)
    }

    private fun dataStart(wav: ByteArray): Int? {
        var p = 12
        while (p + 8 <= wav.size) {
            val len = (wav[p + 4].toInt() and 0xff) or ((wav[p + 5].toInt() and 0xff) shl 8) or
                ((wav[p + 6].toInt() and 0xff) shl 16) or ((wav[p + 7].toInt() and 0xff) shl 24)
            if (wav.decodeToString(p, p + 4) == "data") return p + 8
            p += 8 + len + (len and 1)
        }
        return null
    }

    fun silence(ms: Int, sampleRate: Int = 16000): ByteArray = encodePcm16(ShortArray(sampleRate * ms / 1000), sampleRate)
}
