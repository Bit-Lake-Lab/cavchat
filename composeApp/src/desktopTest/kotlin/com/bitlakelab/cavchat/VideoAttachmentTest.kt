package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.media.Wav
import com.bitlakelab.cavchat.platform.PickedFile
import com.bitlakelab.cavchat.platform.VideoFrames
import com.bitlakelab.cavchat.ui.chat.Attachments
import com.bitlakelab.cavchat.ui.chat.PendingAttachment
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A video attached on the desktop, through ffmpeg: stills and the sound track. Skipped where
 * ffmpeg is not installed (the attachment then says so).
 */
class VideoAttachmentTest {
    @AfterTest
    fun tearDown() { stopKoin() }

    private fun ffmpeg(): String? = listOf("/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/usr/bin/ffmpeg").firstOrNull { File(it).canExecute() }

    @Test
    fun aClipBecomesStillsAndItsSound(): Unit = runBlocking {
        val tool = ffmpeg() ?: return@runBlocking println("ffmpeg not installed: skipped")
        val dir = Files.createTempDirectory("cavchat-video").toFile()
        val clip = File(dir, "clip.mp4")
        val made = ProcessBuilder(
            tool, "-v", "error", "-f", "lavfi", "-i", "testsrc=duration=3:size=320x240:rate=10",
            "-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-shortest", "-pix_fmt", "yuv420p", "-y", clip.path,
        ).redirectErrorStream(true).start().waitFor()
        assertEquals(0, made)
        val frames = startKoin { modules(com.bitlakelab.cavchat.platform.desktopModule) }.koin.get<VideoFrames>()
        val file = PickedFile("clip.mp4", "video/mp4", clip.readBytes())

        val a = Attachments.video(file, frames, File(dir, "tmp").path, withSound = true, desktop = true)
        assertEquals(PendingAttachment.Kind.Video, a.kind)
        assertEquals(3, a.frames.size) // one a second
        assertTrue(a.durationMs in 2_900..3_100, "${a.durationMs}")
        val sound = assertNotNull(a.audio)
        assertTrue((Wav.info(sound)?.durationMs ?: 0) in 2_800..3_100)
        assertTrue(File(dir, "tmp").listFiles().orEmpty().isEmpty(), "the copy is removed")

        // a model that does not hear gets no sound
        assertNull(Attachments.video(file, frames, File(dir, "tmp").path, withSound = false, desktop = true).audio)
        dir.deleteRecursively()
    }
}
