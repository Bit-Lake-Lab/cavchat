package com.bitlakelab.cavchat.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.abs

private class DesktopRecorder : AudioRecorder {
    override val level = MutableStateFlow(0f)
    override val recording = MutableStateFlow(false)
    private var line: TargetDataLine? = null
    private var worker: Thread? = null
    private val out = ByteArrayOutputStream()

    override fun start(): Boolean {
        if (recording.value) return true
        val format = AudioFormat(AudioRecorder.SAMPLE_RATE.toFloat(), 16, 1, true, false)
        val l = runCatching { AudioSystem.getTargetDataLine(format).apply { open(format); start() } }.getOrNull() ?: return false
        out.reset()
        line = l
        recording.value = true
        worker = thread(name = "cavchat-recorder", isDaemon = true) {
            val buf = ByteArray(3200)
            while (recording.value) {
                val n = l.read(buf, 0, buf.size)
                if (n <= 0) continue
                var peak = 0
                var i = 0
                while (i + 1 < n) {
                    peak = maxOf(peak, abs(((buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)).toShort().toInt()))
                    i += 2
                }
                synchronized(out) { out.write(buf, 0, n) }
                level.value = peak / 32768f
            }
        }
        return true
    }

    override fun stop(): ByteArray? {
        if (!recording.value) return null
        recording.value = false
        line?.run { stop(); close() }
        worker?.join(500)
        line = null
        level.value = 0f
        val pcm = synchronized(out) { out.toByteArray() }
        return if (pcm.isEmpty()) null else Wav.wrapPcm16(pcm, AudioRecorder.SAMPLE_RATE)
    }
}

internal class DesktopPlayer : AudioPlayer {
    override val playing = MutableStateFlow(false)
    private var clip: Clip? = null

    override fun play(wav: ByteArray) {
        stop()
        val c = runCatching {
            AudioSystem.getClip().apply { open(AudioSystem.getAudioInputStream(ByteArrayInputStream(wav))) }
        }.getOrNull() ?: return
        c.addLineListener { if (it.type == LineEvent.Type.STOP) playing.value = false }
        clip = c
        c.start()
        playing.value = true
    }

    override fun stop() {
        clip?.run { stop(); close() }
        clip = null
        playing.value = false
    }
}

@Composable
actual fun rememberAudioRecorder(): AudioRecorder {
    val r = remember { DesktopRecorder() }
    DisposableEffect(r) { onDispose { r.stop() } }
    return r
}

@Composable
actual fun rememberAudioPlayer(): AudioPlayer {
    val p = remember { DesktopPlayer() }
    DisposableEffect(p) { onDispose { p.stop() } }
    return p
}

/** The OS asks on first use of the microphone (macOS: the terminal or app running the JVM). */
@Composable
actual fun rememberMicPermission(): (onResult: (Boolean) -> Unit) -> Unit = remember { { it(true) } }
