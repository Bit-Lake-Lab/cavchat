package com.bitlakelab.iagallery.feature.scrapbook

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.bitlakelab.cavs.mesh.Mask
import com.bitlakelab.iagallery.media.Png
import com.bitlakelab.iagallery.platform.Files
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A photo ready for Magic touch: its pixels (ARGB) at most [MAX_SIDE] on a side, and the same as PNG. */
class ScrapPhoto(val width: Int, val height: Int, val argb: IntArray) {
    val png: ByteArray by lazy { Png.encode(argb, width, height) }

    companion object {
        const val MAX_SIDE = 768

        fun from(bitmap: ImageBitmap, maxSide: Int = MAX_SIDE): ScrapPhoto {
            val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
            val w = maxOf(1, (bitmap.width * scale).toInt())
            val h = maxOf(1, (bitmap.height * scale).toInt())
            val src = if (w == bitmap.width && h == bitmap.height) bitmap else ImageBitmap(w, h).also { out ->
                Canvas(out).drawImageRect(
                    bitmap, IntOffset.Zero, IntSize(bitmap.width, bitmap.height), IntOffset.Zero, IntSize(w, h),
                    Paint().apply { filterQuality = FilterQuality.Medium },
                )
            }
            val px = IntArray(w * h)
            src.readPixels(px, 0, 0, w, h)
            return ScrapPhoto(w, h, px)
        }
    }
}

/** What Magic touch's mask makes: a tinted overlay to show, and the cutout itself. */
object Cutouts {
    /** The mask's value (0..255) at the photo's pixel ([x], [y]), the mask scaled to the photo. */
    private fun alphaAt(mask: Mask, x: Int, y: Int, w: Int, h: Int): Int {
        val mx = (x.toLong() * mask.width / w).toInt().coerceIn(0, mask.width - 1)
        val my = (y.toLong() * mask.height / h).toInt().coerceIn(0, mask.height - 1)
        return mask.alpha[my * mask.width + mx].toInt() and 0xff
    }

    /** The mask over the photo in [rgb], half transparent where the object is. */
    fun overlay(mask: Mask, w: Int, h: Int, rgb: Int = 0x2979FF): ByteArray {
        val px = IntArray(w * h) { i ->
            val a = alphaAt(mask, i % w, i / w, w, h)
            ((a * 140 / 255) shl 24) or (rgb and 0xffffff)
        }
        return Png.encode(px, w, h)
    }

    /** Share of the photo's pixels the mask holds (above one half). */
    fun coverage(mask: Mask): Float {
        if (mask.alpha.isEmpty()) return 0f
        return mask.alpha.count { (it.toInt() and 0xff) > 127 }.toFloat() / mask.alpha.size
    }

    /** The photo's pixels under the mask, cropped to them with a small margin; null when the mask is empty. */
    fun cut(photo: ScrapPhoto, mask: Mask, margin: Int = 4): Cutout? {
        val w = photo.width
        val h = photo.height
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        val a = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val v = alphaAt(mask, x, y, w, h)
            // soft edge: below a quarter is out, above three quarters fully in
            val alpha = ((v - 64) * 2).coerceIn(0, 255)
            a[y * w + x] = alpha
            if (alpha > 0) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        if (maxX < 0) return null
        minX = (minX - margin).coerceAtLeast(0); minY = (minY - margin).coerceAtLeast(0)
        maxX = (maxX + margin).coerceAtMost(w - 1); maxY = (maxY + margin).coerceAtMost(h - 1)
        val cw = maxX - minX + 1
        val ch = maxY - minY + 1
        val px = IntArray(cw * ch) { i ->
            val x = minX + i % cw
            val y = minY + i / cw
            val p = photo.argb[y * w + x]
            val alpha = minOf(a[y * w + x], p ushr 24)
            (alpha shl 24) or (p and 0xffffff)
        }
        return Cutout(Png.encode(px, cw, ch), cw, ch)
    }
}

class Cutout(val png: ByteArray, val width: Int, val height: Int)

/** A cutout on the page: where (its centre, as a share of the page) and how wide (a share of the page's width). */
@Serializable
data class Sticker(val id: String, val file: String, val x: Float, val y: Float, val widthShare: Float, val aspect: Float)

@Serializable
data class ScrapPage(val stickers: List<Sticker> = emptyList())

/** The page and its cutouts, in `<data dir>/scrapbook/`. */
class ScrapbookStore(dataDir: String) {
    val dir = Files.join(dataDir, "scrapbook")
    private val pagePath = Files.join(dir, "page.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun load(): ScrapPage = Files.readText(pagePath)?.let { runCatching { json.decodeFromString(ScrapPage.serializer(), it) }.getOrNull() }
        ?: ScrapPage()

    fun save(page: ScrapPage) {
        Files.mkdirs(dir)
        Files.writeText(pagePath, json.encodeToString(ScrapPage.serializer(), page))
    }

    /** Stores [cutout] and returns its file name. */
    fun saveCutout(id: String, cutout: Cutout): String {
        Files.mkdirs(dir)
        val name = "$id.png"
        Files.writeBytes(Files.join(dir, name), cutout.png)
        return name
    }

    fun path(file: String) = Files.join(dir, file)

    fun delete(file: String) = Files.delete(Files.join(dir, file))
}
