package com.bitlakelab.cavchat.support

import com.bitlakelab.cavchat.platform.PickedFile

/** Re-encodes an image as JPEG, at most [maxSide] pixels on its longest side; null if it cannot be read. */
fun interface JpegEncoder {
    fun encode(bytes: ByteArray, maxSide: Int, quality: Int): ByteArray?
}

/** The platform's image codec: Android's Bitmap, UIKit on iOS, Skia on desktop. */
expect fun platformJpegEncoder(): JpegEncoder

/**
 * Makes a picked image fit a ticket, as the web widget does: at most 1600 px a side, as JPEG,
 * stepping the quality and then the size down until it is small enough for five to travel in
 * one request. A small JPEG or PNG goes as it is.
 */
class ReportImages(private val encoder: JpegEncoder = platformJpegEncoder()) {

    sealed interface Result {
        data class Ready(val image: ReportImage) : Result
        /** Not an image the platform can read. */
        data object Unreadable : Result
        /** Still over Support's limit at the smallest step. */
        data object TooLarge : Result
    }

    fun prepare(file: PickedFile): Result {
        if (file.bytes.isEmpty()) return Result.Unreadable
        if (file.mime in KEPT_AS_IS && file.bytes.size <= KEEP_BELOW_BYTES && looksLike(file.mime, file.bytes)) {
            return Result.Ready(ReportImage(safeName(file.name, file.mime), file.mime, file.bytes))
        }
        var smallest: ByteArray? = null
        for (side in SIDES) {
            for (quality in QUALITIES) {
                val jpeg = encoder.encode(file.bytes, side, quality) ?: return Result.Unreadable
                if (jpeg.size <= SupportLimits.IMAGE_TARGET_BYTES) return Result.Ready(ReportImage(safeName(file.name, JPEG), JPEG, jpeg))
                if (smallest == null || jpeg.size < smallest.size) smallest = jpeg
            }
        }
        val best = smallest ?: return Result.Unreadable
        return if (best.size <= SupportLimits.IMAGE_MAX_BYTES) Result.Ready(ReportImage(safeName(file.name, JPEG), JPEG, best))
        else Result.TooLarge
    }

    companion object {
        const val JPEG = "image/jpeg"
        private val KEPT_AS_IS = setOf(JPEG, "image/png")
        /** The web widget keeps images under this as they are. */
        const val KEEP_BELOW_BYTES = 300 * 1024
        private val SIDES = listOf(SupportLimits.IMAGE_MAX_SIDE, 1280, 1024)
        private val QUALITIES = listOf(85, 72, 60)

        /** The file's name with the extension of what is sent, without anything odd in it. */
        fun safeName(name: String, mime: String): String {
            val base = name.substringBeforeLast('.').filter { it.isLetterOrDigit() || it in "._- " }.trim().take(60).ifBlank { "image" }
            return base + if (mime == "image/png") ".png" else ".jpg"
        }

        /** Whether [bytes] start as a JPEG or PNG does (Support checks the same). */
        fun looksLike(mime: String, bytes: ByteArray): Boolean = when (mime) {
            JPEG -> bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
            "image/png" -> bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
            else -> false
        }
    }
}
