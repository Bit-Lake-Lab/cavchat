package com.bitlakelab.iagallery.media

/** Audio files to the WAV the runtime takes (`Part.Audio`). */
object AudioFiles {
    /** Longest clip sent to a model, as in Gallery's Audio Scribe. */
    const val MAX_SECONDS = 30

    /** WAV as it is; other formats decoded by the platform to 16-bit mono WAV; null when it cannot. */
    fun toWav(bytes: ByteArray, mime: String): ByteArray? =
        if (Wav.info(bytes) != null) bytes else runCatching { decodeToWav(bytes, mime, MAX_SECONDS) }.getOrNull()
}

/** Decodes a compressed audio file (MP3, AAC/M4A, ...) to 16-bit mono WAV, at most [maxSeconds]. */
internal expect fun decodeToWav(bytes: ByteArray, mime: String, maxSeconds: Int): ByteArray?
