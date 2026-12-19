package com.bitlakelab.cavchat.media

import java.io.ByteArrayInputStream
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem

/**
 * Java Sound reads WAV, AIFF and AU. Compressed audio (MP3, AAC) and a video's sound go through
 * ffmpeg when it is on the PATH; without it they cannot be read on the desktop.
 */
internal actual fun decodeToWav(bytes: ByteArray, mime: String, maxSeconds: Int): ByteArray? =
    runCatching { javaSound(bytes, maxSeconds) }.getOrNull() ?: ffmpeg(bytes, maxSeconds)

private fun javaSound(bytes: ByteArray, maxSeconds: Int): ByteArray {
    val input = AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes))
    val src = input.format
    val target = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, src.sampleRate, 16, src.channels, src.channels * 2, src.sampleRate, false)
    val pcm = AudioSystem.getAudioInputStream(target, input).use { s ->
        val max = (src.sampleRate * maxSeconds).toInt() * src.channels * 2
        s.readNBytes(max)
    }
    return Wav.encodePcm16(PcmMix.toMono(pcm, src.channels), src.sampleRate.toInt())
}

/** 16 kHz mono 16-bit WAV of the first [maxSeconds] of [bytes]' sound, by ffmpeg; null without it or a sound. */
private fun ffmpeg(bytes: ByteArray, maxSeconds: Int): ByteArray? {
    val tool = (System.getenv("PATH").orEmpty().split(File.pathSeparator) + listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"))
        .map { File(it, "ffmpeg") }.firstOrNull { it.canExecute() } ?: return null
    val dir = kotlin.io.path.createTempDirectory("cavchat-audio").toFile()
    return try {
        val input = File(dir, "in").apply { writeBytes(bytes) }
        val output = File(dir, "out.wav")
        val p = ProcessBuilder(
            tool.path, "-v", "error", "-i", input.path, "-vn", "-ac", "1", "-ar", "16000", "-t", maxSeconds.toString(),
            "-c:a", "pcm_s16le", "-y", output.path,
        ).redirectErrorStream(true).start()
        p.inputStream.readBytes()
        if (p.waitFor() == 0 && output.length() > 44) output.readBytes().takeIf { Wav.info(it) != null } else null
    } catch (_: Exception) {
        null
    } finally {
        dir.deleteRecursively()
    }
}
