package com.bitlakelab.iagallery.feature.voice

import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.media.AudioPlayer
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.platform.SystemTts
import com.bitlakelab.iagallery.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

class VoiceException(message: String) : RuntimeException(message)

/**
 * Dictation and read-aloud: the platform's engines, or the speech models of the catalog (tasks
 * `asr` and `tts`, run by the runtime's `transcribe` and `speak`), as chosen in Settings › Speech.
 */
class VoiceService(
    private val engines: EngineManager,
    private val manager: ModelManager,
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
    private val systemTts: SystemTts,
    private val player: AudioPlayer,
    private val scope: CoroutineScope,
) {
    /** What was last done with a model, for the screen and for logs. */
    data class Report(val model: String, val what: String, val ms: Long)

    private val _reading = MutableStateFlow<String?>(null)
    /** The text being read aloud. */
    val reading: StateFlow<String?> = _reading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _voices = MutableStateFlow<List<String>>(emptyList())
    /** The voices of the last speech model used. */
    val voices: StateFlow<List<String>> = _voices.asStateFlow()

    private val _last = MutableStateFlow<Report?>(null)
    val last: StateFlow<Report?> = _last.asStateFlow()

    private var job: Job? = null

    val systemTtsAvailable: Boolean get() = systemTts.available

    fun asrModels(): List<CatalogEntry> = catalog.catalog.value.models.filter { it.supports("asr") && !it.isSystem && it.runnable }
    fun ttsModels(): List<CatalogEntry> = catalog.catalog.value.models.filter { it.supports("tts") && !it.isSystem && it.runnable }

    /** Speech models in the catalog that this runtime does not run yet (its `status`), shown as coming. */
    fun pendingModels(task: String): List<CatalogEntry> = catalog.catalog.value.models.filter { it.supports(task) && !it.isSystem && !it.runnable }

    private fun chosen(id: String, list: List<CatalogEntry>) = id.takeIf { it != SYSTEM }?.let { c -> list.firstOrNull { it.id == c } }

    // the runtime runs speech models on the CPU only (MESH-E-UNSUPPORTED on the GPU)
    private fun cpu(e: CatalogEntry) = manager.ensureOptions(e).copy(device = com.bitlakelab.cavs.mesh.Device.Cpu)

    fun clearError() { _error.value = null }
    fun fail(message: String) { _error.value = message }

    /**
     * The clip as text, by the chosen speech-to-text model; with the platform's engine chosen (a
     * platform that only listens live, or none), by the first downloaded model.
     */
    suspend fun transcribe(wav: ByteArray, allowDownload: Boolean = false): String {
        val models = asrModels()
        val e = chosen(settings.settings.value.asrEngine, models)
            ?: models.firstOrNull { manager.isInstalled(it.id) }
            ?: throw VoiceException("No speech-to-text model is downloaded: pick one in Settings › Speech.")
        if (!allowDownload && !manager.isInstalled(e.id)) throw VoiceException("${e.displayName} is not downloaded: download it in Settings › Speech.")
        val start = TimeSource.Monotonic.markNow()
        manager.prepare(e, cpu(e)).collect {}
        val text = engines.client.transcribe(e.model, wav).text.trim()
        _last.value = Report(e.displayName, "transcribed ${com.bitlakelab.iagallery.media.Wav.info(wav)?.durationMs ?: 0} ms of audio: \"$text\"", start.elapsedNow().inWholeMilliseconds)
        println("IAG voice: ${_last.value}")
        return text
    }

    /** Reads [text] aloud; reading the same text again stops it. [allowDownload]: fetch a missing voice model (scripts). */
    fun read(text: String, allowDownload: Boolean = false) {
        if (_reading.value == text) {
            stop()
            return
        }
        stop()
        val clean = speakable(text)
        if (clean.isBlank()) return
        val s = settings.settings.value
        val e = chosen(s.ttsEngine, ttsModels())
        _reading.value = text
        if (e == null) {
            if (!systemTts.available) {
                _reading.value = null
                fail("This platform has no speech engine: pick a voice model in Settings › Speech.")
                return
            }
            systemTts.speak(clean, s.language, s.ttsSpeed)
            job = scope.launch {
                withTimeoutOrNull(2_000) { systemTts.speaking.first { it } }
                systemTts.speaking.first { !it }
                if (_reading.value == text) _reading.value = null
            }
            return
        }
        job = scope.launch {
            try {
                if (!allowDownload && !manager.isInstalled(e.id)) throw VoiceException("${e.displayName} is not downloaded: download it in Settings › Speech.")
                manager.prepare(e, cpu(e)).collect {}
                for (chunk in chunks(clean)) {
                    val start = TimeSource.Monotonic.markNow()
                    val speech = engines.client.speak(e.model, chunk, s.ttsVoice.ifBlank { null }, if (takesSpeed(e)) s.ttsSpeed else 1f)
                    if (speech.voices.isNotEmpty()) _voices.value = usableVoices(e, speech.voices)
                    val audioMs = com.bitlakelab.iagallery.media.Wav.info(speech.wav)?.durationMs ?: 0
                    _last.value = Report(e.displayName, "spoke ${chunk.length} characters as $audioMs ms of audio", start.elapsedNow().inWholeMilliseconds)
                    println("IAG voice: ${_last.value}")
                    player.play(speech.wav)
                    withTimeoutOrNull(2_000) { player.playing.first { it } }
                    player.playing.first { !it }
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                fail(ModelManager.describe(t))
            } finally {
                if (_reading.value == text) _reading.value = null
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        player.stop()
        systemTts.stop()
        _reading.value = null
    }

    companion object {
        /**
         * Whether a speech model takes a speed: Kokoro does; Pocket TTS and Phonon refuse any
         * speed but 1. Null is the platform's engine, which does.
         */
        fun takesSpeed(e: CatalogEntry?): Boolean = e == null || e.model.startsWith("kokoro")

        /** Whether a speech model reads only English text (Kokoro: its other voices take phonemes). */
        fun englishOnly(e: CatalogEntry?): Boolean = e != null && e.model.startsWith("kokoro")

        /**
         * The voices worth offering: for Kokoro the English ones (American `a*_`, British `b*_`);
         * its other languages' voices read phonemes, not text.
         */
        fun usableVoices(e: CatalogEntry?, voices: List<String>): List<String> =
            if (englishOnly(e)) voices.filter { it.length > 2 && it[0] in "ab" && it[2] == '_' } else voices

        const val SYSTEM = "system"

        /** Markdown and code fences out, as a person would read it. */
        fun speakable(markdown: String): String = markdown
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("[*_`#>|]+"), " ")
            .replace(Regex("^\\s*[-+]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{2,}"), "\n")
            .trim()

        /** Sentences grouped up to [max] characters, so speech starts before the whole text is made. */
        fun chunks(text: String, max: Int = 300): List<String> {
            val sentences = Regex("[^.!?\\n]+[.!?]*\\s*").findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            for (s in sentences) {
                var piece = s
                while (piece.length > max) {
                    val cut = piece.lastIndexOf(' ', max).takeIf { it > max / 2 } ?: max
                    if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
                    out += piece.take(cut).trim()
                    piece = piece.drop(cut).trim()
                }
                if (cur.isNotEmpty() && cur.length + 1 + piece.length > max) { out += cur.toString(); cur.clear() }
                if (piece.isNotEmpty()) { if (cur.isNotEmpty()) cur.append(' '); cur.append(piece) }
            }
            if (cur.isNotEmpty()) out += cur.toString()
            return out
        }
    }
}
