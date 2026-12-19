package com.bitlakelab.cavchat.platform

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** With ffmpeg on the PATH (skipped otherwise): a 3 s clip with a tone. */
class VideoForChatTest {
    private val ffmpeg = listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin").map { File(it, "ffmpeg") }.firstOrNull { it.canExecute() }

    private fun clip(withSound: Boolean): File {
        val out = File.createTempFile("cavchat-clip", ".mp4")
        val args = mutableListOf(ffmpeg!!.path, "-v", "error", "-f", "lavfi", "-i", "testsrc=duration=3:size=320x240:rate=10")
        if (withSound) args += listOf("-f", "lavfi", "-i", "sine=frequency=440:duration=3")
        args += listOf("-pix_fmt", "yuv420p", "-shortest", "-y", out.path)
        check(ProcessBuilder(args).redirectErrorStream(true).start().waitFor() == 0)
        return out
    }

    @Test
    fun aClipBecomesStillsAndItsSound() = runBlocking {
        if (ffmpeg == null) return@runBlocking
        val f = clip(withSound = true)
        try {
            val v = assertNotNull(DesktopVideoFrames().forChat(f.path, audio = true))
            assertEquals(3, v.frames.size)
            assertTrue(v.frames.all { it.jpeg.size > 100 && it.jpeg[0] == 0xFF.toByte() })
            val wav = assertNotNull(v.audioWav)
            assertEquals("RIFF", wav.copyOfRange(0, 4).decodeToString())
            // 3 s of 16 kHz mono 16-bit, give or take the encoder's padding
            assertTrue(wav.size in 90_000..100_000, "${wav.size}")
            assertNull(DesktopVideoFrames().forChat(f.path, audio = false)!!.audioWav)
        } finally {
            f.delete()
        }
    }

    @Test
    fun aSilentClipHasNoSound() = runBlocking {
        if (ffmpeg == null) return@runBlocking
        val f = clip(withSound = false)
        try {
            assertNull(DesktopVideoFrames().forChat(f.path, audio = true)!!.audioWav)
        } finally {
            f.delete()
        }
    }
}
