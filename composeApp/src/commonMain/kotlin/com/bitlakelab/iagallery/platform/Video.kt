package com.bitlakelab.iagallery.platform

/** A still of a video, as JPEG, at [atMs]. */
class VideoFrame(val atMs: Long, val jpeg: ByteArray)

class VideoScan(val durationMs: Long, val frames: List<VideoFrame>)

/** Reads stills out of a video file with the platform's decoder. */
interface VideoFrames {
    /** Null when this platform cannot read videos; [onFrame] reports progress (frames done, frames in all). */
    suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit = { _, _ -> }): VideoScan?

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

object NoVideoFrames : VideoFrames {
    override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? = null
}
