package com.bitlakelab.iagallery.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVAssetImageGenerator
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.duration
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGSizeMake
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMake
import platform.Foundation.NSURL
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
internal class IosVideoFrames : VideoFrames {
    override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? =
        withContext(Dispatchers.IO) {
            val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(path), options = null)
            val duration = (CMTimeGetSeconds(asset.duration) * 1000).toLong()
            if (duration <= 0) return@withContext null
            val gen = AVAssetImageGenerator(asset = asset).apply {
                appliesPreferredTrackTransform = true
                maximumSize = CGSizeMake(maxSide.toDouble(), maxSide.toDouble())
                requestedTimeToleranceBefore = CMTimeMake(0, 1)
                requestedTimeToleranceAfter = CMTimeMake(0, 1)
            }
            val times = VideoFrames.times(duration, everyMs, maxFrames)
            val frames = times.mapIndexedNotNull { i, t ->
                val cg = gen.copyCGImageAtTime(CMTimeMake(t, 1000), null, null) ?: return@mapIndexedNotNull null
                val data = UIImageJPEGRepresentation(UIImage.imageWithCGImage(cg), 0.85)
                CGImageRelease(cg)
                val bytes = data?.let { d -> ByteArray(d.length.toInt()).also { b -> if (b.isNotEmpty()) b.usePinned { memcpy(it.addressOf(0), d.bytes, d.length) } } }
                    ?: return@mapIndexedNotNull null
                onFrame(i + 1, times.size)
                VideoFrame(t, bytes)
            }
            VideoScan(duration, frames)
        }
}
