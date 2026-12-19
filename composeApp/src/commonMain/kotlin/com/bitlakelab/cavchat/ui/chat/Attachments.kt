package com.bitlakelab.cavchat.ui.chat

import com.bitlakelab.cavchat.platform.forChat
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.PickedFile
import com.bitlakelab.cavchat.platform.VideoFrames

/** What can be attached to a message, and the help to make each kind ready to send. */
object Attachments {
    /** A text file longer than this is cut: the model's context is a few thousand tokens. */
    const val MAX_TEXT_CHARS = 24_000

    /** Stills taken from a video: one a second, at most [MAX_FRAMES], at most [FRAME_SIDE] pixels a side. */
    const val FRAME_EVERY_MS = 1_000L
    const val MAX_FRAMES = 6
    const val FRAME_SIDE = 512

    /** A video's sound is cut after this much: what the models take in one clip. */
    const val MAX_SOUND_MS = 30_000L

    class Failed(message: String) : Exception(message)

    /** [file] as text for the model; fails for a file that is not text. */
    fun textFile(file: PickedFile): PendingAttachment {
        val bytes = file.bytes
        if (bytes.isEmpty()) throw Failed("\u201C${file.name}\u201D is empty.")
        // a text file has no NUL bytes; a binary one (a PDF, an image) has many
        if (bytes.take(8192).count { it == 0.toByte() } > 0) throw Failed("\u201C${file.name}\u201D is not a text file: only text files can be attached.")
        var text = bytes.decodeToString().removePrefix("\uFEFF")
        if (text.length > MAX_TEXT_CHARS) text = text.take(MAX_TEXT_CHARS) + "\n[… cut: the file goes on]"
        return PendingAttachment(PendingAttachment.Kind.Text, file.name, "text/plain", text.encodeToByteArray())
    }

    /**
     * [file] as a model takes a video: a few stills and, with [withSound], its sound as WAV.
     * The platform reads it from a copy in [scratchDir], removed afterwards.
     */
    suspend fun video(file: PickedFile, frames: VideoFrames, scratchDir: String, withSound: Boolean, desktop: Boolean): PendingAttachment {
        Files.mkdirs(scratchDir)
        val ext = file.name.substringAfterLast('.', "mp4").lowercase().take(5)
        val path = Files.join(scratchDir, "video-${kotlin.random.Random.nextLong().toULong()}.$ext")
        Files.writeBytes(path, file.bytes)
        try {
            val v = frames.forChat(path, audio = withSound, maxFrames = MAX_FRAMES, maxSide = FRAME_SIDE, maxAudioMs = MAX_SOUND_MS)
                ?: throw Failed("Can't read \u201C${file.name}\u201D on this " + (if (desktop) "computer." else "device."))
            return PendingAttachment(
                PendingAttachment.Kind.Video, file.name, "image/jpeg", v.frames.first().jpeg,
                frames = v.frames.map { it.jpeg }, audio = v.audioWav, durationMs = v.durationMs, note = v.note,
            )
        } finally {
            Files.delete(path)
        }
    }

    /** Whether a model with these capabilities takes [a]; a video needs sight (its sound is optional). */
    fun supported(a: PendingAttachment, vision: Boolean, audio: Boolean): Boolean = when (a.kind) {
        PendingAttachment.Kind.Image, PendingAttachment.Kind.Video -> vision
        PendingAttachment.Kind.Audio -> audio
        PendingAttachment.Kind.Text -> true
    }

    /** "images and audio": what [unsupported] attachments are, for a message. */
    fun describe(unsupported: List<PendingAttachment>): String = unsupported.map {
        when (it.kind) {
            PendingAttachment.Kind.Image -> "images"
            PendingAttachment.Kind.Video -> "videos"
            PendingAttachment.Kind.Audio -> "audio"
            PendingAttachment.Kind.Text -> "files"
        }
    }.distinct().let { if (it.size <= 1) it.joinToString() else it.dropLast(1).joinToString(", ") + " or " + it.last() }
}
