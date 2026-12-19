package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.ui.models.ModelTrait
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The model picker's filters and badges, on both catalog formats. */
class ModelTraitTest {
    private val unified = parseCatalog(PICKER_CATALOG).models.associateBy { it.id }

    @Test
    fun badgesFollowTheCapabilities() {
        assertEquals(
            listOf(ModelTrait.Vision, ModelTrait.Video, ModelTrait.Audio, ModelTrait.Tools, ModelTrait.Reasoning),
            ModelTrait.badges(unified.getValue("gemma-4-e2b-it")),
        )
        assertEquals(emptyList(), ModelTrait.badges(unified.getValue("smollm2-135m-instruct")))
        assertEquals(listOf(ModelTrait.Dictation), ModelTrait.badges(unified.getValue("parakeet-tdt-0.6b-v3")))
        assertEquals(listOf(ModelTrait.ReadAloud), ModelTrait.badges(unified.getValue("kokoro-82m")))
    }

    @Test
    fun filtersNarrowChatAndSpeechModelsApart() {
        fun ids(vararg f: ModelTrait) = unified.values.filter { ModelTrait.matches(it, f.toSet()) }.map { it.id }.toSet()
        assertEquals(unified.keys, ids())
        assertEquals(setOf("gemma-4-e2b-it", "smollm2-135m-instruct"), ids(ModelTrait.Text))
        assertEquals(setOf("gemma-4-e2b-it"), ids(ModelTrait.Video))
        assertEquals(setOf("gemma-4-e2b-it"), ids(ModelTrait.Vision, ModelTrait.Reasoning))
        assertEquals(setOf("parakeet-tdt-0.6b-v3"), ids(ModelTrait.Dictation))
        assertEquals(setOf("parakeet-tdt-0.6b-v3", "kokoro-82m"), ids(ModelTrait.Dictation, ModelTrait.ReadAloud))
        assertEquals(setOf("gemma-4-e2b-it", "kokoro-82m"), ids(ModelTrait.Audio, ModelTrait.ReadAloud))
    }

    @Test
    fun theFormerCatalogsNamesMapToTheSameTraits() {
        val old = parseCatalog(
            """{"schema":1,"models":[
              {"id":"g","displayName":"G","model":"g","capabilities":["text","image","thinking"],"tasks":["llm_chat"]},
              {"id":"asr","displayName":"Parakeet","model":"p","capabilities":["transcribe"],"tasks":["asr"]},
              {"id":"tts","displayName":"Kokoro","model":"k","capabilities":["speak"],"tasks":["tts"]}]}""",
        ).models.associateBy { it.id }
        assertEquals(listOf(ModelTrait.Vision, ModelTrait.Video, ModelTrait.Reasoning), ModelTrait.badges(old.getValue("g")))
        assertTrue(ModelTrait.Dictation.of(old.getValue("asr")))
        assertTrue(ModelTrait.ReadAloud.of(old.getValue("tts")))
        assertFalse(ModelTrait.Text.of(old.getValue("tts")))
    }

    @Test
    fun searchLooksAtNameIdFamilyAndDescription() {
        val g = unified.getValue("gemma-4-e2b-it")
        assertTrue(ModelTrait.search(g, "gemma"))
        assertTrue(ModelTrait.search(g, "GEMMA 4"))
        assertTrue(ModelTrait.search(g, "e2b"))
        assertTrue(ModelTrait.search(g, "images"))
        assertFalse(ModelTrait.search(g, "kokoro"))
    }
}

/** A small unified catalog (`version` 4): a multimodal model CavCode shares, a text one, dictation, read-aloud. */
const val PICKER_CATALOG = """{
  "version": 4,
  "models": [
    {"id": "gemma-4-e2b-it", "ref": "gemma-4-e2b-it@v2", "name": "Gemma 4 E2B", "family": "gemma",
     "kind": "chat", "products": ["chat", "code"],
     "description": "Google's small multimodal model: text, images and audio, tools and thinking.",
     "capabilities": {"text": true, "vision": true, "audio": true, "tools": true, "reasoning": true},
     "size_bytes": 2684354560, "min_ram_gb": 6, "recommended": {"chat": "small"}, "license": "gemma"},
    {"id": "smollm2-135m-instruct", "ref": "smollm2-135m-instruct@v1", "name": "SmolLM2 135M", "family": "smollm",
     "kind": "chat", "products": ["chat"], "description": "A tiny text model, quick anywhere.",
     "capabilities": {"text": true}, "size_bytes": 104857600, "license": "apache-2.0"},
    {"id": "parakeet-tdt-0.6b-v3", "name": "Parakeet TDT 0.6B", "kind": "speech_to_text", "products": ["chat"],
     "description": "Dictation in 25 European languages.", "capabilities": {"speech_to_text": true}, "size_bytes": 681574400},
    {"id": "kokoro-82m", "name": "Kokoro 82M", "kind": "text_to_speech", "products": ["chat"],
     "description": "Natural English voices.", "capabilities": {"text_to_speech": true}, "size_bytes": 335544320,
     "voices": [{"id": "af_heart", "name": "Heart", "language": "en-US"}, {"id": "bm_george", "name": "George", "language": "en-GB"}]}
  ]
}"""
