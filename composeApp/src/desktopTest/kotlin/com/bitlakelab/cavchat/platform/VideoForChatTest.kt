package com.bitlakelab.cavchat.platform

import com.bitlakelab.cavchat.media.Wav
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Clips are made with ffmpeg (skipped without it); each way of reading them is tried on its own. */
class VideoForChatTest {
    private val ffmpeg = DesktopVideoFrames.findTool("ffmpeg")
    private val mac = System.getProperty("os.name").orEmpty().startsWith("Mac")
    private val made = mutableListOf<File>()

    @AfterTest
    fun tearDown() {
        made.forEach { it.delete() }
    }

    /** 3 s at 320×240 with a 440 Hz tone; HEVC in a .mov like an iPhone's when [hevc]. */
    private fun clip(withSound: Boolean, hevc: Boolean = false): File {
        val out = File.createTempFile("cavchat-clip", if (hevc) ".mov" else ".mp4").also { made += it }
        val args = mutableListOf(ffmpeg!!, "-v", "error", "-f", "lavfi", "-i", "testsrc=duration=3:size=320x240:rate=10")
        if (withSound) args += listOf("-f", "lavfi", "-i", "sine=frequency=440:duration=3")
        args += if (hevc) listOf("-c:v", "hevc_videotoolbox", "-tag:v", "hvc1") else listOf("-pix_fmt", "yuv420p")
        if (withSound) args += listOf("-c:a", "aac")
        args += listOf("-shortest", "-y", out.path)
        check(ProcessBuilder(args).redirectErrorStream(true).start().waitFor() == 0)
        return out
    }

    private fun assertStillsAndSound(v: VideoForChat?) {
        assertNotNull(v)
        assertEquals(3, v.frames.size)
        assertTrue(v.frames.all { it.jpeg.size > 100 && it.jpeg[0] == 0xFF.toByte() && it.jpeg[1] == 0xD8.toByte() })
        assertEquals(listOf(500L, 1500L, 2500L), v.frames.map { it.atMs })
        val wav = assertNotNull(v.audioWav)
        val info = assertNotNull(Wav.info(wav))
        assertEquals(16_000, info.sampleRate)
        assertEquals(1, info.channels)
        assertEquals(16, info.bitsPerSample)
        // a plain 44-byte header, about 3 s
        assertEquals(44 + info.dataBytes, wav.size)
        assertTrue(info.durationMs in 2_900..3_100, "${info.durationMs}")
        assertNull(v.note)
    }

    @Test
    fun withFfmpeg() = runBlocking {
        if (ffmpeg == null) return@runBlocking
        val frames = DesktopVideoFrames(osName = "Linux")
        assertStillsAndSound(frames.forChat(clip(withSound = true).path, audio = true))
        assertNull(frames.forChat(clip(withSound = true).path, audio = false)!!.audioWav)
        assertEquals("This video has no sound.", frames.forChat(clip(withSound = false).path, audio = true)!!.note)
    }

    @Test
    fun macOsOwnFrameworksWithoutFfmpeg() = runBlocking {
        if (ffmpeg == null || !mac) return@runBlocking
        val frames = DesktopVideoFrames(osName = "Mac OS X", tool = { null })
        assertStillsAndSound(frames.forChat(clip(withSound = true).path, audio = true))
        // an iPhone's HEVC
        assertStillsAndSound(frames.forChat(clip(withSound = true, hevc = true).path, audio = true))
        val silent = frames.forChat(clip(withSound = false).path, audio = true)!!
        assertNull(silent.audioWav)
        assertEquals("This video has no sound.", silent.note)
    }

    @Test
    fun withoutAnyDecoderNothingBreaks() = runBlocking {
        if (ffmpeg == null) return@runBlocking
        val path = clip(withSound = true).path
        assertNull(DesktopVideoFrames(osName = "Linux", tool = { null }).forChat(path, audio = true))
        // Windows' own decoder is not here: no PowerShell
        if (!File("C:\\").exists()) assertNull(DesktopVideoFrames(osName = "Windows 11", tool = { null }).forChat(path, audio = true))
        assertNull(DesktopVideoFrames(osName = "Mac OS X").forChat("/nonexistent/video.mp4", audio = true))
    }

    @Test
    fun stillsWithoutSoundSayWhy() = runBlocking {
        val stillsOnly = object : VideoFrames {
            override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit) =
                VideoScan(2_000, listOf(VideoFrame(1_000, byteArrayOf(1))))
        }
        val v = stillsOnly.forChat("x.mp4", audio = true)!!
        assertNull(v.audioWav)
        assertEquals("The video's sound is not included: this computer cannot read it.", v.note)
        assertNull(stillsOnly.forChat("x.mp4", audio = false)!!.note)

        val broken = object : VideoFrames {
            override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan =
                error("decoder crashed")
        }
        assertNull(broken.forChat("x.mp4", audio = true))
    }

    @Test
    fun anyPcm16WavBecomesAPlainOne() {
        // WAVE_FORMAT_EXTENSIBLE and a padding chunk, as afconvert writes
        val pcm = ByteArray(32_000) { (it % 7).toByte() }
        val fmt = ByteArray(40).also { f ->
            fun putShort(at: Int, v: Int) { f[at] = v.toByte(); f[at + 1] = (v shr 8).toByte() }
            fun putInt(at: Int, v: Int) { for (i in 0..3) f[at + i] = (v shr (8 * i)).toByte() }
            putShort(0, 0xFFFE); putShort(2, 1); putInt(4, 16_000); putInt(8, 32_000); putShort(12, 2); putShort(14, 16)
        }
        fun chunk(id: String, body: ByteArray): ByteArray {
            val len = body.size
            return id.encodeToByteArray() + byteArrayOf(len.toByte(), (len shr 8).toByte(), (len shr 16).toByte(), (len shr 24).toByte()) + body
        }
        val body = "WAVE".encodeToByteArray() + chunk("fmt ", fmt) + chunk("FLLR", ByteArray(12)) + chunk("data", pcm)
        val wav = "RIFF".encodeToByteArray() + byteArrayOf(body.size.toByte(), (body.size shr 8).toByte(), (body.size shr 16).toByte(), 0) + body
        val plain = assertNotNull(Wav.plainPcm16(wav, 30_000))
        assertEquals(44 + 32_000, plain.size)
        assertTrue(plain.copyOfRange(44, plain.size).contentEquals(pcm))
        // cut to the first half second
        assertEquals(44 + 16_000, Wav.plainPcm16(wav, 500)!!.size)
        assertNull(Wav.plainPcm16(Wav.wrapPcm16(ByteArray(0), 16_000), 1_000))
        assertNull(Wav.plainPcm16(byteArrayOf(1, 2, 3), 1_000))
    }
}
