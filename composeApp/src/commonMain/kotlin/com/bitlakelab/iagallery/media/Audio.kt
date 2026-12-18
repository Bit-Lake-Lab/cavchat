package com.bitlakelab.iagallery.media

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

/**
 * Records the microphone as 16 kHz mono 16-bit PCM. [level] is 0..1 for a meter; [start] returns
 * false when the microphone cannot be opened (no permission, no device).
 */
interface AudioRecorder {
    val level: StateFlow<Float>
    val recording: StateFlow<Boolean>
    fun start(): Boolean
    /** Stops and returns the clip as WAV (null when nothing was recorded). */
    fun stop(): ByteArray?

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}

/** Plays a WAV clip; one at a time. */
interface AudioPlayer {
    val playing: StateFlow<Boolean>
    fun play(wav: ByteArray)
    fun stop()
}

@Composable
expect fun rememberAudioRecorder(): AudioRecorder

@Composable
expect fun rememberAudioPlayer(): AudioPlayer

/** Asks for the microphone when needed; calls back with whether it may be used. */
@Composable
expect fun rememberMicPermission(): (onResult: (Boolean) -> Unit) -> Unit
