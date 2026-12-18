package com.bitlakelab.iagallery.media

import com.bitlakelab.iagallery.platform.toNSData
import kotlinx.cinterop.get
import platform.AVFAudio.AVAudioFile
import platform.AVFAudio.AVAudioPCMBuffer
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSFileManager
import platform.Foundation.writeToFile
import kotlin.random.Random

internal actual fun decodeToWav(bytes: ByteArray, mime: String, maxSeconds: Int): ByteArray? {
    val ext = when {
        "mpeg" in mime || "mp3" in mime -> "mp3"
        "mp4" in mime || "m4a" in mime || "aac" in mime -> "m4a"
        "aiff" in mime -> "aiff"
        "caf" in mime -> "caf"
        else -> "m4a"
    }
    val path = NSTemporaryDirectory() + "iag-audio-${Random.nextLong()}.$ext"
    if (!bytes.toNSData().writeToFile(path, atomically = true)) return null
    try {
        val file = AVAudioFile(forReading = NSURL.fileURLWithPath(path), error = null)
        val format = file.processingFormat
        val rate = format.sampleRate
        val frames = minOf(file.length, (rate * maxSeconds).toLong()).toUInt()
        val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = frames)
        if (!file.readIntoBuffer(buffer, frameCount = frames, error = null)) return null
        val n = buffer.frameLength.toInt()
        val channels = format.channelCount.toInt()
        val data = buffer.floatChannelData ?: return null
        val mono = FloatArray(n) { i ->
            var s = 0f
            for (c in 0 until channels) s += data[c]!![i]
            s / channels
        }
        return Wav.encodePcm16(PcmMix.fromFloats(mono), rate.toInt())
    } finally {
        NSFileManager.defaultManager.removeItemAtPath(path, null)
    }
}
