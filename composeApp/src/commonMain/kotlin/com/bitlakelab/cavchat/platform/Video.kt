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
 */
class VideoForChat(val durationMs: Long, val frames: List<VideoFrame>, val audioWav: ByteArray?)

/** At most [maxFrames] stills, one a second, of at most [maxSide] px; the first [maxAudioMs] of sound when [audio]. */
suspend fun VideoFrames.forChat(
    path: String,
    audio: Boolean,
    maxFrames: Int = 16,
    maxSide: Int = 768,
    maxAudioMs: Long = 30_000,
    onFrame: (Int, Int) -> Unit = { _, _ -> },
): VideoForChat? {
    val scan = scan(path, everyMs = 1_000, maxFrames = maxFrames, maxSide = maxSide, onFrame = onFrame) ?: return null
    if (scan.frames.isEmpty()) return null
    return VideoForChat(scan.durationMs, scan.frames, if (audio) audioTrack(path, maxAudioMs) else null)
}

object NoVideoFrames : VideoFrames {
    override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? = null
}
