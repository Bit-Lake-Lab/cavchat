package com.bitlakelab.iagallery.platform

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal class AndroidVideoFrames : VideoFrames {
    override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? =
        withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(path)
                val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val times = VideoFrames.times(duration, everyMs, maxFrames)
                val frames = times.mapIndexedNotNull { i, t ->
                    val full = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return@mapIndexedNotNull null
                    val scale = minOf(1f, maxSide.toFloat() / maxOf(full.width, full.height))
                    val b = if (scale < 1f) Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true) else full
                    val out = ByteArrayOutputStream()
                    b.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    if (b !== full) b.recycle()
                    full.recycle()
                    onFrame(i + 1, times.size)
                    VideoFrame(t, out.toByteArray())
                }
                VideoScan(duration, frames)
            } finally {
                if (Build.VERSION.SDK_INT >= 29) r.close() else r.release()
            }
        }
}
