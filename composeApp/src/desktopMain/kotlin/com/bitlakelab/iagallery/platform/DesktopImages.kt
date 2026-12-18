package com.bitlakelab.iagallery.platform

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface

internal object DesktopImages {
    private const val MAX_EDGE = 2048

    /** Decodes with Skia, caps the longest side, re-encodes as PNG. */
    fun normalize(bytes: ByteArray): ByteArray? = runCatching {
        val img = Image.makeFromEncoded(bytes)
        val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(img.width, img.height))
        if (scale >= 1f) return@runCatching img.encodeToData(EncodedImageFormat.PNG)?.bytes
        val w = (img.width * scale).toInt().coerceAtLeast(1)
        val h = (img.height * scale).toInt().coerceAtLeast(1)
        val surface = Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(img, Rect.makeWH(w.toFloat(), h.toFloat()), Paint())
        surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)?.bytes
    }.getOrNull()
}
