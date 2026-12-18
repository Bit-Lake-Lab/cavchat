package com.bitlakelab.iagallery

import com.bitlakelab.cavs.mesh.Mask
import com.bitlakelab.iagallery.feature.scrapbook.Cutouts
import com.bitlakelab.iagallery.feature.scrapbook.ScrapPage
import com.bitlakelab.iagallery.feature.scrapbook.ScrapPhoto
import com.bitlakelab.iagallery.feature.scrapbook.ScrapbookStore
import com.bitlakelab.iagallery.feature.scrapbook.Sticker
import com.bitlakelab.iagallery.media.Png
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ScrapbookTest {
    @Test
    fun pngIsWellFormed() {
        assertEquals(0xCBF43926.toInt(), Png.crc32("123456789".encodeToByteArray()))
        assertEquals(0x11E60398, Png.adler32("Wikipedia".encodeToByteArray()))
        val png = Png.encode(IntArray(3 * 2) { 0xff00ff00.toInt() }, 3, 2)
        assertContentEquals(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10), png.copyOf(8))
        // IHDR: width 3, height 2, 8 bits, RGBA
        assertContentEquals(byteArrayOf(0, 0, 0, 3, 0, 0, 0, 2, 8, 6), png.copyOfRange(16, 26))
        // ends with IEND and its fixed CRC
        assertContentEquals(byteArrayOf(0xAE.toByte(), 0x42, 0x60, 0x82.toByte()), png.copyOfRange(png.size - 4, png.size))
    }

    @Test
    fun aCutoutKeepsTheMaskedPixelsCropped() {
        // a 10x10 photo, the mask (at half the resolution) covering a 2x2 block: the photo's 4x4 at (4,4)
        val photo = ScrapPhoto(10, 10, IntArray(100) { 0xff112233.toInt() })
        val alpha = ByteArray(25)
        for (y in 2..3) for (x in 2..3) alpha[y * 5 + x] = 0xff.toByte()
        val mask = Mask(5, 5, alpha)
        assertEquals(4f / 25, Cutouts.coverage(mask))
        val cut = assertNotNull(Cutouts.cut(photo, mask, margin = 1))
        assertEquals(6, cut.width)
        assertEquals(6, cut.height)
        assertNull(Cutouts.cut(photo, Mask(5, 5, ByteArray(25))))
    }

    @Test
    fun thePageIsKept() {
        val store = ScrapbookStore(TestPlatform().dataDir)
        val page = ScrapPage(listOf(Sticker("a", "a.png", 0.5f, 0.5f, 0.4f, 1.5f)))
        store.save(page)
        assertEquals(page, store.load())
    }
}
