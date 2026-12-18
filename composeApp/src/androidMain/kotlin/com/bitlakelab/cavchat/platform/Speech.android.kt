package com.bitlakelab.cavchat.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/** Android's TextToSpeech, started on first use. */
class AndroidTts(private val context: Context) : SystemTts {
    override val available = true
    override val speaking = MutableStateFlow(false)
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: (() -> Unit)? = null

    private fun engine(): TextToSpeech = tts ?: TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) pending?.invoke() else speaking.value = false
        pending = null
    }.also { t ->
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { speaking.value = true }
            override fun onDone(utteranceId: String?) { speaking.value = false }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { speaking.value = false }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { speaking.value = false }
        })
        tts = t
    }

    override fun speak(text: String, language: String, rate: Float) {
        val t = engine()
        val go = {
            t.language = Locale.forLanguageTag(language)
            t.setSpeechRate(rate)
            speaking.value = true
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cavchat")
        }
        if (ready) go() else pending = { go() }
    }

    override fun stop() {
        tts?.stop()
        speaking.value = false
    }
}

/** Android's recognizer activity: it listens and returns the text. */
@Composable
actual fun rememberSystemDictation(language: String, onText: (String) -> Unit, onError: (String) -> Unit): SystemDictation? {
    val text = rememberUpdatedState(onText)
    val error = rememberUpdatedState(onError)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { text.value(it) }
        }
    }
    return remember(language) {
        object : SystemDictation {
            override val fromRecording = false
            override fun listen() {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                try {
                    launcher.launch(intent)
                } catch (e: ActivityNotFoundException) {
                    error.value("This device has no speech recognizer: pick a speech model in Settings › Speech.")
                }
            }
            override suspend fun transcribe(wav: ByteArray): String = error("Android's recognizer listens live")
        }
    }
}
