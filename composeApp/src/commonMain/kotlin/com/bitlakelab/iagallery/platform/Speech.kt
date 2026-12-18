package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The platform's text to speech: Android's TextToSpeech, iOS's AVSpeechSynthesizer, macOS's `say`. */
interface SystemTts {
    val available: Boolean
    val speaking: StateFlow<Boolean>

    /** [language] is a BCP 47 tag; [rate] 1 is the platform's normal speed. */
    fun speak(text: String, language: String, rate: Float = 1f)
    fun stop()
}

object NoSystemTts : SystemTts {
    override val available = false
    override val speaking: StateFlow<Boolean> = MutableStateFlow(false)
    override fun speak(text: String, language: String, rate: Float) {}
    override fun stop() {}
}

/** The platform's speech recognition. */
interface SystemDictation {
    /**
     * True: the app records a clip and hands it to [transcribe] (iOS's Speech framework); false:
     * [listen] does everything, with the platform's own screen (Android's recognizer).
     */
    val fromRecording: Boolean
    fun listen()
    suspend fun transcribe(wav: ByteArray): String
}

/** The platform's dictation, null where it has none (desktop). Text goes to [onText], failures to [onError]. */
@Composable
expect fun rememberSystemDictation(language: String, onText: (String) -> Unit, onError: (String) -> Unit): SystemDictation?
