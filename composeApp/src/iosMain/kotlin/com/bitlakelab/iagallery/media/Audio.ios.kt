package com.bitlakelab.iagallery.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.bitlakelab.iagallery.platform.toByteArray
import com.bitlakelab.iagallery.platform.toNSData
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioApplication
import platform.AVFAudio.AVAudioApplicationRecordPermissionGranted
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfFile
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.math.pow

@OptIn(ExperimentalForeignApi::class)
private class IosRecorder : AudioRecorder {
    override val level = MutableStateFlow(0f)
    override val recording = MutableStateFlow(false)
    private var recorder: AVAudioRecorder? = null
    private var meter: Job? = null
    private val path = NSTemporaryDirectory() + "iag-recording.wav"

    override fun start(): Boolean {
        if (recording.value) return true
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayAndRecord, AVAudioSessionCategoryOptionDefaultToSpeaker, null)
        session.setActive(true, null)
        NSFileManager.defaultManager.removeItemAtPath(path, null)
        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatLinearPCM,
            AVSampleRateKey to AudioRecorder.SAMPLE_RATE.toDouble(),
            AVNumberOfChannelsKey to 1,
            AVLinearPCMBitDepthKey to 16,
            AVLinearPCMIsFloatKey to false,
            AVLinearPCMIsBigEndianKey to false,
        )
        val r = AVAudioRecorder(uRL = NSURL.fileURLWithPath(path), settings = settings, error = null)
        r.meteringEnabled = true
        if (!r.record()) return false
        recorder = r
        recording.value = true
        meter = MainScope().launch {
            while (recording.value) {
                r.updateMeters()
                val db = r.averagePowerForChannel(0u)
                level.value = 10.0.pow(db / 20.0).toFloat().coerceIn(0f, 1f)
                delay(80)
            }
        }
        return true
    }

    override fun stop(): ByteArray? {
        if (!recording.value) return null
        recording.value = false
        meter?.cancel()
        recorder?.stop()
        recorder = null
        level.value = 0f
        val bytes = NSData.dataWithContentsOfFile(path)?.toByteArray() ?: return null
        // AVAudioRecorder may add chunks before the data; the runtime gets a plain WAV
        return if (Wav.info(bytes) != null) bytes else AudioFiles.toWav(bytes, "audio/wav")
    }
}

@OptIn(ExperimentalForeignApi::class)
internal class IosPlayer : AudioPlayer {
    override val playing = MutableStateFlow(false)
    private var player: AVAudioPlayer? = null
    private var watch: Job? = null

    override fun play(wav: ByteArray) {
        stop()
        val p = AVAudioPlayer(data = wav.toNSData(), error = null)
        player = p
        p.play()
        playing.value = true
        watch = MainScope().launch {
            while (p.playing) delay(100)
            playing.value = false
        }
    }

    override fun stop() {
        watch?.cancel()
        player?.stop()
        player = null
        playing.value = false
    }
}

@Composable
actual fun rememberAudioRecorder(): AudioRecorder {
    val r = remember { IosRecorder() }
    DisposableEffect(r) { onDispose { r.stop() } }
    return r
}

@Composable
actual fun rememberAudioPlayer(): AudioPlayer {
    val p = remember { IosPlayer() }
    DisposableEffect(p) { onDispose { p.stop() } }
    return p
}

@Composable
actual fun rememberMicPermission(): (onResult: (Boolean) -> Unit) -> Unit = remember {
    { onResult ->
        if (AVAudioApplication.sharedInstance.recordPermission == AVAudioApplicationRecordPermissionGranted) {
            onResult(true)
        } else {
            AVAudioApplication.requestRecordPermissionWithCompletionHandler { granted ->
                dispatch_async(dispatch_get_main_queue()) { onResult(granted) }
            }
        }
    }
}
