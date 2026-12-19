package com.bitlakelab.cavchat.support

import com.bitlakelab.cavchat.platform.PickedFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ReportImagesTest {
    private val jpegHead = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    /** An encoder whose output size is [size] of the side and quality it is asked for, recording the calls. */
    private class FakeEncoder(val size: (side: Int, quality: Int) -> Int?) : JpegEncoder {
        val calls = mutableListOf<Pair<Int, Int>>()
        override fun encode(bytes: ByteArray, maxSide: Int, quality: Int): ByteArray? {
            calls += maxSide to quality
            return size(maxSide, quality)?.let { n -> ByteArray(n).also { if (n >= 3) { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() } } }
        }
    }

    @Test
    fun aSmallJpegGoesAsItIs() {
        val encoder = FakeEncoder { _, _ -> error("not re-encoded") }
        val bytes = jpegHead + ByteArray(1000)
        val r = assertIs<ReportImages.Result.Ready>(ReportImages(encoder).prepare(PickedFile("photo.jpg", "image/jpeg", bytes)))
        assertTrue(r.image.bytes.contentEquals(bytes))
        assertEquals("photo.jpg", r.image.name)
    }

    @Test
    fun aLargeImageIsShrunkTo1600PixelsFirst() {
        val encoder = FakeEncoder { _, _ -> 400_000 }
        val r = assertIs<ReportImages.Result.Ready>(ReportImages(encoder).prepare(PickedFile("Screen Shot.png", "image/png", ByteArray(5_000_000))))
        assertEquals(listOf(1600 to 85), encoder.calls)
        assertEquals("image/jpeg", r.image.mime)
        assertEquals("Screen Shot.jpg", r.image.name)
    }

    @Test
    fun theQualityThenTheSizeStepDownUntilItFits() {
        val encoder = FakeEncoder { side, q -> if (side == 1280 && q == 72) 700_000 else 1_500_000 }
        val r = assertIs<ReportImages.Result.Ready>(ReportImages(encoder).prepare(PickedFile("a.jpg", "image/jpeg", ByteArray(3_000_000))))
        assertEquals(listOf(1600 to 85, 1600 to 72, 1600 to 60, 1280 to 85, 1280 to 72), encoder.calls)
        assertEquals(700_000, r.image.bytes.size)
    }

    @Test
    fun theSmallestTryIsKeptWhenNoneReachesTheTargetButItIsUnderTheLimit() {
        val encoder = FakeEncoder { side, q -> 900_000 + side + q }
        val r = assertIs<ReportImages.Result.Ready>(ReportImages(encoder).prepare(PickedFile("a.jpg", "image/jpeg", ByteArray(3_000_000))))
        assertEquals(900_000 + 1024 + 60, r.image.bytes.size)
    }

    @Test
    fun anImageStillOverTheLimitIsRefused() {
        val encoder = FakeEncoder { _, _ -> SupportLimits.IMAGE_MAX_BYTES + 1 }
        assertIs<ReportImages.Result.TooLarge>(ReportImages(encoder).prepare(PickedFile("a.jpg", "image/jpeg", ByteArray(9_000_000))))
    }

    @Test
    fun whatCannotBeReadIsRefused() {
        assertIs<ReportImages.Result.Unreadable>(ReportImages(FakeEncoder { _, _ -> null }).prepare(PickedFile("a.heic", "image/heic", ByteArray(500_000))))
        assertIs<ReportImages.Result.Unreadable>(ReportImages(FakeEncoder { _, _ -> 10 }).prepare(PickedFile("a.jpg", "image/jpeg", ByteArray(0))))
        // called a JPEG but not one: re-encoded, not trusted
        val encoder = FakeEncoder { _, _ -> null }
        assertIs<ReportImages.Result.Unreadable>(ReportImages(encoder).prepare(PickedFile("a.jpg", "image/jpeg", ByteArray(100))))
        assertEquals(1, encoder.calls.size)
    }

    @Test
    fun namesAreKeptSafe() {
        assertEquals("my photo.jpg", ReportImages.safeName("my photo.HEIC", "image/jpeg"))
        assertEquals("image.png", ReportImages.safeName("\"/\\.png", "image/png"))
    }
}
