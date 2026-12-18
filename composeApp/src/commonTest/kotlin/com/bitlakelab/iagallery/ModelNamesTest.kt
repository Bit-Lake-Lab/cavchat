package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.feature.voice.VoiceService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelNamesTest {
    @Test
    fun modelNamesKeepTheirRepresentation() {
        assertEquals("gemma-4-e4b-it", CatalogRepository.modelName("gemma-4-e4b-it@latest"))
        assertEquals("gemma-4-e4b-it", CatalogRepository.modelName("gemma-4-e4b-it@v2"))
        // as the runtime lists an installed representation, and as a catalog asks for it
        assertEquals("embeddinggemma-2#hf", CatalogRepository.modelName("embeddinggemma-2@v1#hf"))
        assertEquals("embeddinggemma-2#hf", CatalogRepository.modelName("embeddinggemma-2#hf"))
    }

    @Test
    fun onlyKokoroTakesASpeedAndItsEnglishVoices() {
        fun entry(model: String) = CatalogEntry(id = model, displayName = model, model = model)
        val kokoro = entry("kokoro-82m")
        val pocket = entry("pocket-tts-fr")
        assertTrue(VoiceService.takesSpeed(null))
        assertTrue(VoiceService.takesSpeed(kokoro))
        assertFalse(VoiceService.takesSpeed(pocket))
        assertFalse(VoiceService.takesSpeed(entry("phonon-31m-en")))
        val voices = listOf("af_heart", "am_adam", "bf_emma", "bm_george", "ef_dora", "jf_alpha", "zf_xiaobei")
        assertEquals(listOf("af_heart", "am_adam", "bf_emma", "bm_george"), VoiceService.usableVoices(kokoro, voices))
        assertEquals(voices, VoiceService.usableVoices(pocket, voices))
    }
}
