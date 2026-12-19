package com.bitlakelab.cavchat.support

import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt

/** Skia: decoded, drawn smaller on white (JPEG has no transparency), encoded as JPEG. */
actual fun platformJpegEncoder(): JpegEncoder = JpegEncoder { bytes, maxSide, quality ->
    runCatching {
        val image = Image.makeFromEncoded(bytes)
        if (image.width <= 0 || image.height <= 0) return@runCatching null
        val scale = minOf(1f, maxSide.toFloat() / maxOf(image.width, image.height))
        val w = (image.width * scale).roundToInt().coerceAtLeast(1)
        val h = (image.height * scale).roundToInt().coerceAtLeast(1)
        val surface = Surface.makeRasterN32Premul(w, h)
        surface.canvas.clear(Color.WHITE)
        surface.canvas.drawImageRect(
            image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()),
            FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), Paint(), true,
        )
        surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, quality)?.bytes
    }.getOrNull()
}
