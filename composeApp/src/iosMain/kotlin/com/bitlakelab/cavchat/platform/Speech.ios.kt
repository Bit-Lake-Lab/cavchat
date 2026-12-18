package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.AVSpeechUtteranceDefaultSpeechRate
import platform.Foundation.NSLocale
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Speech.SFSpeechRecognizer
import platform.Speech.SFSpeechRecognizerAuthorizationStatus
import platform.Speech.SFSpeechURLRecognitionRequest
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** AVSpeechSynthesizer. */
class IosTts : SystemTts {
    override val available = true
    override val speaking = MutableStateFlow(false)
    private val synth = AVSpeechSynthesizer()
    // the delegate is a weak reference: this keeps it
    private val delegate = Delegate(speaking)

    init {
        synth.delegate = delegate
    }

    private class Delegate(val speaking: MutableStateFlow<Boolean>) : NSObject(), AVSpeechSynthesizerDelegateProtocol {
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) {
            speaking.value = false
        }
    }

    override fun speak(text: String, language: String, rate: Float) {
        synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        val u = AVSpeechUtterance.speechUtteranceWithString(text)
        AVSpeechSynthesisVoice.voiceWithLanguage(language)?.let { u.voice = it }
        u.rate = (AVSpeechUtteranceDefaultSpeechRate * rate).coerceIn(0f, 1f)
        speaking.value = true
        synth.speakUtterance(u)
    }

    override fun stop() {
        synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        speaking.value = false
    }
}

/** The Speech framework on a recorded clip (on the device when the language allows it). */
@Composable
actual fun rememberSystemDictation(language: String, onText: (String) -> Unit, onError: (String) -> Unit): SystemDictation? =
    remember(language) {
        object : SystemDictation {
            override val fromRecording = true
            override fun listen() {}
            override suspend fun transcribe(wav: ByteArray): String {
                authorize()
                val path = NSTemporaryDirectory() + "cavchat-dictation.wav"
                Files.writeBytes(path, wav)
                return recognize(path, language)
            }
        }
    }

private suspend fun authorize() = suspendCancellableCoroutine { c ->
    SFSpeechRecognizer.requestAuthorization { status ->
        if (status == SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusAuthorized) c.resume(Unit)
        else c.resumeWithException(IllegalStateException("Speech recognition is not allowed (Settings › Privacy › Speech Recognition)."))
    }
}

@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
private suspend fun recognize(path: String, language: String): String = suspendCancellableCoroutine { c ->
    val recognizer = SFSpeechRecognizer(locale = NSLocale(localeIdentifier = language))
    if (!recognizer.isAvailable()) {
        c.resumeWithException(IllegalStateException("The system recognizer is not available for $language."))
        return@suspendCancellableCoroutine
    }
    val request = SFSpeechURLRecognitionRequest(uRL = NSURL.fileURLWithPath(path))
    var done = false
    val task = recognizer.recognitionTaskWithRequest(request) { result, error ->
        if (done) return@recognitionTaskWithRequest
        when {
            error != null -> { done = true; c.resumeWithException(IllegalStateException(error.localizedDescription)) }
            result != null && result.isFinal() -> { done = true; c.resume(result.bestTranscription.formattedString) }
        }
    }
    c.invokeOnCancellation { task.cancel() }
}
