package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.Capability
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.ModelKind
import com.bitlakelab.cavchat.catalog.Product
import com.bitlakelab.cavchat.catalog.normalized
import com.bitlakelab.cavchat.catalog.parseCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The unified catalog of the model hub, `cavchat/catalog.json` v4 (cavchat-cloud docs/MODELS.md §2). */
internal const val UNIFIED_CATALOG = """
{
  "version": 4,
  "signing_key": "d95b26a0d020f7c6bd71959bbaa08a28b90fbb3fabb1e9a18c8e1e48e4edb57c",
  "models": [
    {
      "id": "gemma-4-e4b-it", "ref": "gemma-4-e4b-it@v2", "name": "Gemma 4 E4B", "family": "gemma",
      "kind": "chat", "description": "Sees and hears.",
      "products": ["chat", "code"],
      "capabilities": {"text": true, "vision": true, "audio": true, "tools": true, "reasoning": true,
                       "speech_to_text": false, "text_to_speech": false},
      "context_length": 32768, "size_bytes": 4300000000, "min_ram_gb": 8,
      "recommended": {"chat": "small"},
      "sampling": {"temperature": 1.0, "top_p": 0.95, "top_k": 64},
      "license": "Gemma", "license_url": "https://ai.google.dev/gemma/terms", "license_file": "cavchat/licenses/gemma/LICENSE",
      "source": {"model": "google/gemma-4-E4B-it", "model_url": "https://huggingface.co/google/gemma-4-E4B-it", "author": "Google"},
      "something_new": {"kept": "out"}
    },
    {
      "id": "qwen3.5-0.8b", "ref": "qwen3.5-0.8b@v1", "name": "Qwen3.5 0.8B", "kind": "chat",
      "products": ["chat"], "capabilities": {"text": true, "reasoning": true},
      "size_bytes": 812345678, "min_ram_gb": 4, "recommended": null
    },
    {
      "id": "whisper-small", "ref": "whisper-small@v1", "name": "Whisper Small", "kind": "speech_to_text",
      "products": ["chat"], "capabilities": {"speech_to_text": true}, "size_bytes": 480000000
    },
    {
      "id": "kokoro", "ref": "kokoro@v1", "name": "Kokoro", "kind": "text_to_speech",
      "products": ["chat"], "capabilities": {"text_to_speech": true}, "size_bytes": 330000000,
      "voices": [{"id": "af_heart", "name": "Heart", "language": "en-US"}, {"id": "bf_emma", "name": "Emma", "language": "en-GB"}]
    }
  ]
}
"""

class UnifiedCatalogTest {
    @Test
    fun readsTheUnifiedCatalog() {
        val c = parseCatalog(UNIFIED_CATALOG)
        assertEquals(4, c.version)
        assertEquals("d95b26a0d020f7c6bd71959bbaa08a28b90fbb3fabb1e9a18c8e1e48e4edb57c", c.signingKey)
        assertEquals(listOf("gemma-4-e4b-it", "qwen3.5-0.8b", "whisper-small", "kokoro"), c.models.map { it.id })

        val g = c.models[0]
        // the runtime is asked for the catalog id; the exact reference is kept beside it
        assertEquals("gemma-4-e4b-it", g.model)
        assertEquals("gemma-4-e4b-it@v2", g.ref)
        assertEquals("Gemma 4 E4B", g.displayName)
        assertEquals("gemma", g.family)
        assertEquals(ModelKind.CHAT, g.kind)
        assertEquals(listOf(Product.CHAT, Product.CODE), g.products)
        assertTrue(g.sharedWithCode)
        assertEquals(listOf("text", "vision", "audio", "tools", "reasoning"), g.capabilities)
        assertEquals(4_300_000_000L, g.sizeBytes)
        assertEquals(8.0, g.minRamGb)
        assertEquals(32768, g.contextLength)
        assertEquals(32768, g.defaults.maxContext)
        assertEquals(64, g.defaults.topK)
        assertEquals(0.95f, g.defaults.topP)
        assertEquals("small", g.recommendedFor(Product.CHAT))
        assertNull(g.recommendedFor(Product.CODE))
        assertEquals("Gemma", g.license?.id)
        assertEquals("https://ai.google.dev/gemma/terms", g.license?.url)
        assertEquals("Google", g.author)
        assertEquals("google/gemma-4-E4B-it", g.origin?.repo)
        assertTrue(g.downloadable)
        assertTrue(g.runnable)

        val q = c.models[1]
        assertFalse(q.sharedWithCode)
        assertTrue(q.recommended.isEmpty())
        assertFalse(q.has(Capability.VISION))

        val w = c.models[2]
        assertEquals(ModelKind.SPEECH_TO_TEXT, w.kind)
        assertEquals(listOf("asr"), w.tasks)
        assertTrue(w.has(Capability.TRANSCRIBE))
        assertFalse(w.has(Capability.TEXT))

        val k = c.models[3]
        assertEquals(ModelKind.TEXT_TO_SPEECH, k.kind)
        assertEquals(listOf("af_heart", "bf_emma"), k.voices.map { it.id })
        assertEquals("en-GB", k.voices[1].language)
        assertTrue(k.has(Capability.SPEAK))
    }

    @Test
    fun oldAndNewCapabilityNamesMatchEitherWay() {
        val g = parseCatalog(UNIFIED_CATALOG).models[0]
        // the screens that still ask with the former names find the unified ones
        assertTrue(g.has(Capability.IMAGE))
        assertTrue(g.has(Capability.THINKING))
        assertTrue(g.has(Capability.VISION))
        val old = CatalogEntry(id = "o", displayName = "O", model = "o", capabilities = listOf("text", "image", "thinking", "asr"))
        assertTrue(old.has(Capability.VISION))
        assertTrue(old.has(Capability.REASONING))
        assertTrue(old.has(Capability.SPEECH_TO_TEXT))
        assertFalse(old.has(Capability.AUDIO))
    }

    @Test
    fun tasksFollowTheKindAndCapabilities() {
        val (g, q) = parseCatalog(UNIFIED_CATALOG).models
        assertEquals(listOf("llm_chat", "llm_prompt_lab", "llm_ask_image", "llm_ask_audio", "llm_agent_chat"), g.tasks)
        assertEquals(listOf("llm_chat", "llm_prompt_lab"), q.tasks)
    }

    @Test
    fun theFormerFormatGetsAKindAndProducts() {
        val c = parseCatalog(TestApp.DEFAULT_CATALOG)
        assertEquals(0, c.version)
        val byId = c.models.associateBy { it.id }
        assertEquals(ModelKind.CHAT, byId.getValue("chat").kind)
        assertEquals(ModelKind.OTHER, byId.getValue("embed").kind)
        assertEquals(listOf(Product.CHAT), byId.getValue("chat").products)
        val tts = CatalogEntry(id = "t", displayName = "T", model = "t", capabilities = listOf("tts")).normalized()
        assertEquals(ModelKind.TEXT_TO_SPEECH, tts.kind)
    }

    @Test
    fun aBareRecommendedTierIsCavCodes() {
        val c = parseCatalog("""{"version":4,"models":[{"id":"a","capabilities":{"tools":true},"recommended":"medium"}]}""")
        assertEquals(mapOf(Product.CODE to "medium"), c.models[0].recommended)
        assertEquals(ModelKind.CHAT, c.models[0].kind)
        assertEquals(listOf(Product.CHAT), c.models[0].products)
    }
}
