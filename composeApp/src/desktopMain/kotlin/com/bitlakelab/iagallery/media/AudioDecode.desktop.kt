package com.bitlakelab.iagallery.media

import java.io.ByteArrayInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem

/** Java Sound reads WAV, AIFF and AU; compressed formats (MP3, AAC) are not supported on the desktop. */
internal actual fun decodeToWav(bytes: ByteArray, mime: String, maxSeconds: Int): ByteArray? {
    val input = AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes))
    val src = input.format
    val target = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, src.sampleRate, 16, src.channels, src.channels * 2, src.sampleRate, false)
    val pcm = AudioSystem.getAudioInputStream(target, input).use { s ->
        val max = (src.sampleRate * maxSeconds).toInt() * src.channels * 2
        s.readNBytes(max)
    }
    return Wav.encodePcm16(PcmMix.toMono(pcm, src.channels), src.sampleRate.toInt())
}
