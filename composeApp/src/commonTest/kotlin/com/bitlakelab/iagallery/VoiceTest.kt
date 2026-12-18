package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.feature.voice.VoiceException
import com.bitlakelab.iagallery.feature.voice.VoiceService
import com.bitlakelab.iagallery.media.AudioPlayer
import com.bitlakelab.iagallery.media.Wav
import com.bitlakelab.iagallery.platform.NoSystemTts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class FakePlayer : AudioPlayer {
    val played = mutableListOf<ByteArray>()
    override val playing = MutableStateFlow(false)
    override fun play(wav: ByteArray) { played += wav; playing.value = true; playing.value = false }
    override fun stop() { playing.value = false }
}

private const val SPEECH_CATALOG = """{"schema":1,"models":[
 {"id":"system-asr","displayName":"System","model":"system-asr","tasks":["asr"],"capabilities":["transcribe"],"status":"system"},
 {"id":"asr","displayName":"ASR","model":"asr@v1","tasks":["asr"],"capabilities":["transcribe"]},
 {"id":"tts","displayName":"TTS","model":"tts@v1","tasks":["tts"],"capabilities":["speak"]},
 {"id":"tts-pending","displayName":"Pending","model":"p@v1","tasks":["tts"],"capabilities":["speak"],"status":"runtime-pending"}
]}"""

class VoiceTest {
    @Test
    fun markdownIsReadAsText() {
        assertEquals(
            "Title\nSome bold and a link.\nitem one",
            VoiceService.speakable("# Title\n\nSome **bold** and [a link](http://x).\n\n- item one\n\n```kotlin\ncode()\n```"),
        )
    }

    @Test
    fun longTextIsSpokenInSentenceChunks() {
        val text = (1..30).joinToString(" ") { "Sentence number $it is here." }
        val chunks = VoiceService.chunks(text, max = 100)
        assertTrue(chunks.all { it.length <= 100 }, chunks.toString())
        assertEquals(text, chunks.joinToString(" "))
        assertTrue(chunks.all { it.endsWith(".") })
        // a sentence longer than a chunk is cut at a space
        val long = VoiceService.chunks("word ".repeat(80).trim(), max = 50)
        assertTrue(long.size > 1 && long.all { it.length <= 50 })
    }

    @Test
    fun dictationAndReadAloudUseTheChosenModels() = runTest {
        val app = TestApp(backgroundScope, catalogJson = SPEECH_CATALOG).start()
        val player = FakePlayer()
        val voice = VoiceService(app.engines, app.models, app.catalog, app.settings, NoSystemTts, player, backgroundScope)
        assertEquals(listOf("asr"), voice.asrModels().map { it.id })
        assertEquals(listOf("tts"), voice.ttsModels().map { it.id }, "system and pending entries are not offered")

        val wav = Wav.silence(1000, 16000)
        // the platform's engine chosen, no model downloaded: nothing to fall back on
        assertFailsWith<VoiceException> { voice.transcribe(wav) }
        app.settings.update { it.copy(asrEngine = "asr") }
        assertFailsWith<VoiceException> { voice.transcribe(wav) }
        // a scripted launch may download it
        assertTrue(voice.transcribe(wav, allowDownload = true).startsWith("(demo transcript"))
        // with the platform's engine chosen, a downloaded model is used
        app.settings.update { it.copy(asrEngine = VoiceService.SYSTEM) }
        assertTrue(voice.transcribe(wav).isNotEmpty())

        // no system voice here: a message says so
        voice.read("Hello.")
        assertTrue(voice.error.value!!.contains("Settings"))
        voice.clearError()
        app.settings.update { it.copy(ttsEngine = "tts") }
        voice.read("Hello there. How are you?", allowDownload = true)
        voice.reading.first { it == null }
        assertEquals(null, voice.error.value)
        assertEquals(1, player.played.size, "both sentences fit one chunk")
    }
}
