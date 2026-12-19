package com.bitlakelab.cavchat.support

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Android's Bitmap: decoded at a fitting sample size, scaled, flattened on white, compressed as JPEG. */
actual fun platformJpegEncoder(): JpegEncoder = JpegEncoder { bytes, maxSide, quality ->
    runCatching { encodeJpeg(bytes, maxSide, quality) }.getOrNull()
}

private fun encodeJpeg(bytes: ByteArray, maxSide: Int, quality: Int): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
    val w = (decoded.width * scale).roundToInt().coerceAtLeast(1)
    val h = (decoded.height * scale).roundToInt().coerceAtLeast(1)
    val flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(flat).apply {
        drawColor(android.graphics.Color.WHITE)
        drawBitmap(decoded, null, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    }
    return ByteArrayOutputStream().use { out ->
        flat.compress(Bitmap.CompressFormat.JPEG, quality, out)
        out.toByteArray()
    }
}
