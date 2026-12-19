package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.ChatRequests
import com.bitlakelab.cavchat.feature.chat.FileRecord
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.chat.VideoRecord
import com.bitlakelab.cavchat.platform.PickedFile
import com.bitlakelab.cavchat.ui.chat.Attachments
import com.bitlakelab.cavchat.ui.chat.PendingAttachment
import com.bitlakelab.cavs.mesh.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a message carries to the model: videos as stills (and sound), text files as text. */
class AttachmentsTest {
    private val media = mapOf(
        "f0.jpg" to byteArrayOf(1), "f1.jpg" to byteArrayOf(2), "v.wav" to byteArrayOf(3), "i.jpg" to byteArrayOf(4),
        "notes.txt" to "line one\nline two".encodeToByteArray(),
    )
    private val user = ChatMessageRecord(
        role = MessageRole.User, text = "What happens?", images = listOf("i.jpg"),
        videos = listOf(VideoRecord("clip.mov", listOf("f0.jpg", "f1.jpg"), audio = "v.wav", durationMs = 4_200)),
        files = listOf(FileRecord("notes.txt", "notes.txt")),
    )

    @Test
    fun aModelThatSeesAndHearsGetsStillsThenSoundThenTheFilesText() {
        val parts = ChatRequests.messages(listOf(user), null, media::get).single().parts
        assertEquals(listOf("Image", "Text", "Image", "Image", "Audio", "Text"), parts.map { it::class.simpleName })
        assertEquals("Video \u201Cclip.mov\u201D (4 s): 2 stills in order, then its sound.", (parts[1] as Part.Text).text)
        val text = (parts.last() as Part.Text).text
        assertTrue(text.startsWith("File \u201Cnotes.txt\u201D:\n```\nline one\nline two\n```"), text)
        assertTrue(text.endsWith("What happens?"), text)
    }

    @Test
    fun aModelThatOnlySeesGetsNoSoundAndATextModelOnlyText() {
        val seeing = ChatRequests.messages(listOf(user), null, media::get, images = true, audio = false).single().parts
        assertEquals(0, seeing.count { it is Part.Audio })
        assertEquals("Video \u201Cclip.mov\u201D (4 s): 2 stills in order.", (seeing[1] as Part.Text).text)
        val text = ChatRequests.messages(listOf(user), null, media::get, images = false, audio = false).single().parts
        assertEquals(listOf("Text"), text.map { it::class.simpleName })
    }

    @Test
    fun textFilesAreCheckedAndCut() {
        val ok = Attachments.textFile(PickedFile("a.kt", "text/plain", "fun main() {}".encodeToByteArray()))
        assertEquals(PendingAttachment.Kind.Text, ok.kind)
        assertFailsWith<Attachments.Failed> { Attachments.textFile(PickedFile("a.pdf", "application/pdf", byteArrayOf(37, 80, 68, 70, 0, 0, 1))) }
        assertFailsWith<Attachments.Failed> { Attachments.textFile(PickedFile("empty.txt", "text/plain", ByteArray(0))) }
        val long = Attachments.textFile(PickedFile("big.txt", "text/plain", "x".repeat(Attachments.MAX_TEXT_CHARS + 50).encodeToByteArray()))
        val kept = long.bytes.decodeToString()
        assertTrue(kept.startsWith("x".repeat(Attachments.MAX_TEXT_CHARS)))
        assertTrue(kept.endsWith("[… cut: the file goes on]"))
    }

    @Test
    fun whatAModelTakes() {
        fun a(kind: PendingAttachment.Kind) = PendingAttachment(kind, "x", "x", byteArrayOf())
        assertTrue(Attachments.supported(a(PendingAttachment.Kind.Text), vision = false, audio = false))
        assertFalse(Attachments.supported(a(PendingAttachment.Kind.Video), vision = false, audio = true))
        assertTrue(Attachments.supported(a(PendingAttachment.Kind.Video), vision = true, audio = false))
        assertFalse(Attachments.supported(a(PendingAttachment.Kind.Audio), vision = true, audio = false))
        assertEquals("images or audio", Attachments.describe(listOf(a(PendingAttachment.Kind.Image), a(PendingAttachment.Kind.Audio), a(PendingAttachment.Kind.Image))))
        assertEquals("images, videos or audio", Attachments.describe(listOf(a(PendingAttachment.Kind.Image), a(PendingAttachment.Kind.Video), a(PendingAttachment.Kind.Audio))))
    }

    @Test
    fun theLoadTimeShowsOnlyWhenItIsKnown() {
        val e = com.bitlakelab.cavchat.catalog.CatalogEntry(id = "g", displayName = "Gemma 4 E2B", model = "g")
        fun ready(initMs: Long, loadMs: Long = 0) = com.bitlakelab.cavchat.models.ModelHost.Readiness.Ready(initMs, "native", "cpu", loadMs)
        assertEquals("Gemma 4 E2B · ready in 3.40 s · native · cpu", com.bitlakelab.cavchat.ui.chat.modelLine(e, ready(3_400)))
        // a shared runtime loads on the first message: ready at once says nothing
        assertEquals("Gemma 4 E2B · native · cpu", com.bitlakelab.cavchat.ui.chat.modelLine(e, ready(40)))
        assertEquals("Gemma 4 E2B · ready in 1.20 s · native · cpu", com.bitlakelab.cavchat.ui.chat.modelLine(e, ready(2, loadMs = 1_200)))
        assertEquals("Gemma 4 E2B", com.bitlakelab.cavchat.ui.chat.modelLine(e, null))
    }
}
