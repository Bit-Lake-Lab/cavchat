package com.bitlakelab.iagallery.media

/** Interleaved little-endian PCM16 helpers. */
object PcmMix {
    fun toMono(pcm: ByteArray, channels: Int): ShortArray {
        val frames = pcm.size / 2 / channels.coerceAtLeast(1)
        return ShortArray(frames) { f ->
            var sum = 0
            for (c in 0 until channels) {
                val i = (f * channels + c) * 2
                sum += ((pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
            }
            (sum / channels).toShort()
        }
    }

    fun fromFloats(samples: FloatArray): ShortArray =
        ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
}
