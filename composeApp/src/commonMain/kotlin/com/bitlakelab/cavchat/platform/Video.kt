package com.bitlakelab.cavchat.platform

/** A still of a video, as JPEG, at [atMs]. */
class VideoFrame(val atMs: Long, val jpeg: ByteArray)

class VideoScan(val durationMs: Long, val frames: List<VideoFrame>)

/** Reads stills out of a video file with the platform's decoder. */
interface VideoFrames {
    /** Null when this platform cannot read videos; [onFrame] reports progress (frames done, frames in all). */
    suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit = { _, _ -> }): VideoScan?

    /**
     * The video's sound as 16 kHz mono WAV, its first [maxMs]; null when it has none or this
     * platform cannot read it.
     */
    suspend fun audioTrack(path: String, maxMs: Long): ByteArray? = null

    /** Whether [audioTrack] can read sound here (false: a video's sound is left out). */
    val readsSound: Boolean get() = false

    companion object {
        /** The moments to take: one every [everyMs], spread wider when that would exceed [maxFrames]. */
        fun times(durationMs: Long, everyMs: Long, maxFrames: Int): List<Long> {
            if (durationMs <= 0) return listOf(0)
            val step = maxOf(everyMs, (durationMs + maxFrames - 1) / maxFrames)
            return generateSequence(step / 2) { it + step }.takeWhile { it < durationMs }.take(maxFrames).toList()
                .ifEmpty { listOf(durationMs / 2) }
        }
    }
}

/**
 * A video as the chat sends it to a model: stills spread over it (images) and, for a model that
 * takes audio, its sound. Save the stills as the message's images and the sound as its audio.
 * [note] says why the sound is missing when it was asked for, to show with the attachment.
 */
class VideoForChat(val durationMs: Long, val frames: List<VideoFrame>, val audioWav: ByteArray?, val note: String? = null)

/**
 * At most [maxFrames] stills, one a second, of at most [maxSide] px; the first [maxAudioMs] of
 * sound when [audio]. Null when the video cannot be read here; it never throws.
 */
suspend fun VideoFrames.forChat(
    path: String,
    audio: Boolean,
    maxFrames: Int = 16,
    maxSide: Int = 768,
    maxAudioMs: Long = 30_000,
    onFrame: (Int, Int) -> Unit = { _, _ -> },
): VideoForChat? {
    val scan = attempt { scan(path, everyMs = 1_000, maxFrames = maxFrames, maxSide = maxSide, onFrame = onFrame) }
    if (scan == null || scan.frames.isEmpty()) return null
    if (!audio) return VideoForChat(scan.durationMs, scan.frames, null)
    val sound = attempt { audioTrack(path, maxAudioMs) }
    val note = when {
        sound != null -> null
        readsSound -> "This video has no sound."
        else -> "The video's sound is not included: this computer cannot read it."
    }
    return VideoForChat(scan.durationMs, scan.frames, sound, note)
}

private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
    block()
} catch (c: kotlinx.coroutines.CancellationException) {
    throw c
} catch (_: Throwable) {
    null
}

object NoVideoFrames : VideoFrames {
    override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? = null
}
