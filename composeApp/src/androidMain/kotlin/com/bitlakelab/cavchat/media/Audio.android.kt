package com.bitlakelab.cavchat.media

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

private class AndroidRecorder : AudioRecorder {
    override val level = MutableStateFlow(0f)
    override val recording = MutableStateFlow(false)
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private val out = ByteArrayOutputStream()

    @SuppressLint("MissingPermission") // asked for by rememberMicPermission before start()
    override fun start(): Boolean {
        if (recording.value) return true
        val min = AudioRecord.getMinBufferSize(AudioRecorder.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, AudioRecorder.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192))
        }.getOrNull() ?: return false
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        out.reset()
        record = r
        r.startRecording()
        recording.value = true
        worker = thread(name = "cavchat-recorder") {
            val buf = ShortArray(1600)
            val bytes = ByteArray(buf.size * 2)
            while (recording.value) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) continue
                var peak = 0
                for (i in 0 until n) {
                    val v = buf[i].toInt()
                    peak = maxOf(peak, abs(v))
                    bytes[2 * i] = (v and 0xff).toByte()
                    bytes[2 * i + 1] = (v shr 8 and 0xff).toByte()
                }
                synchronized(out) { out.write(bytes, 0, n * 2) }
                level.value = peak / 32768f
            }
        }
        return true
    }

    override fun stop(): ByteArray? {
        if (!recording.value) return null
        recording.value = false
        worker?.join(500)
        record?.run { runCatching { stop() }; release() }
        record = null
        level.value = 0f
        val pcm = synchronized(out) { out.toByteArray() }
        return if (pcm.isEmpty()) null else Wav.wrapPcm16(pcm, AudioRecorder.SAMPLE_RATE)
    }
}

internal class AndroidPlayer(private val cacheDir: File) : AudioPlayer {
    override val playing = MutableStateFlow(false)
    private var player: MediaPlayer? = null

    override fun play(wav: ByteArray) {
        stop()
        val f = File(cacheDir, "cavchat-play.wav").apply { writeBytes(wav) }
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            setDataSource(f.absolutePath)
            setOnCompletionListener { playing.value = false }
            prepare()
            start()
        }
        playing.value = true
    }

    override fun stop() {
        player?.run { runCatching { stop() }; release() }
        player = null
        playing.value = false
    }
}

@Composable
actual fun rememberAudioRecorder(): AudioRecorder {
    val r = remember { AndroidRecorder() }
    DisposableEffect(r) { onDispose { r.stop() } }
    return r
}

@Composable
actual fun rememberAudioPlayer(): AudioPlayer {
    val context = LocalContext.current
    val p = remember { AndroidPlayer(context.cacheDir) }
    DisposableEffect(p) { onDispose { p.stop() } }
    return p
}

@Composable
actual fun rememberMicPermission(): (onResult: (Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending[0]?.invoke(granted)
        pending[0] = null
    }
    return { onResult ->
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onResult(true)
        } else {
            pending[0] = onResult
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
