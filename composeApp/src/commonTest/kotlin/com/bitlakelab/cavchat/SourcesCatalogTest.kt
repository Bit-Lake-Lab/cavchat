package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.ModelSource
import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.ui.models.ModelSearch
import com.bitlakelab.cavchat.ui.models.ModelTrait
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * Catalog v5 (cavchat-cloud docs/SOURCES.md §4) as serve passes it on: models downloaded from
 * their publishers, each with its version, sources, licence and `retired`, plus serve's own
 * `installed` flags. Entries the registry hides or the engine does not run are never shown.
 */
internal const val SOURCES_CATALOG = """
{
  "version": 5, "serial": 42, "signing_key": "d95b26a0d020f7c6bd71959bbaa08a28b90fbb3fabb1e9a18c8e1e48e4edb57c",
  "importer_latest": 1,
  "models": [
    {
      "id": "qwen3-0.6b", "family": "qwen3", "name": "Qwen3 0.6B", "kind": "chat", "description": "Small and quick.",
      "products": ["chat", "code"],
      "capabilities": {"text": true, "tools": true, "reasoning": true},
      "context_length": 32768, "min_ram_gb": 2, "size_bytes": 522640096,
      "sampling": {"temperature": 0.6, "top_p": 0.95, "top_k": 20},
      "license": "Apache-2.0", "license_url": "https://www.apache.org/licenses/LICENSE-2.0",
      "version": 1, "retired": false, "importer_min": 1,
      "support": {"native": true, "probe": "cavs-mesh 0.8.0", "reason": null},
      "sources": [{"kind": "ollama", "registry": "https://registry.ollama.ai", "repository": "library/qwen3", "tag": "0.6b",
                   "layers": {"model": {"digest": "sha256:7f40", "size": 522640096}}}],
      "convert": {"type": "keep"},
      "installed": false, "update_available": false
    },
    {
      "id": "gemma-3-4b-it", "name": "Gemma 3 4B", "kind": "chat",
      "capabilities": {"text": true, "vision": true}, "size_bytes": 3300000000, "min_ram_gb": 6,
      "license": "Gemma", "license_url": "https://ai.google.dev/gemma/terms",
      "version": 3, "importer_min": 2,
      "sources": [{"kind": "hf", "repo": "ggml-org/gemma-3-4b-it-GGUF", "revision": "0123456789abcdef0123456789abcdef01234567",
                   "files": [{"path": "gemma-3-4b-it-Q4_K_M.gguf", "role": "model", "sha256": "ab", "size": 3300000000}]},
                  {"kind": "ollama", "repository": "library/gemma3", "tag": "4b"}]
    },
    {
      "id": "llama3.2-1b", "name": "Llama 3.2 1B", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 1300000000, "version": 2, "retired": true,
      "sources": [{"kind": "ollama", "repository": "library/llama3.2", "tag": "1b"}]
    },
    {
      "id": "gpt-oss-20b", "name": "gpt-oss 20B", "kind": "chat", "capabilities": {"text": true},
      "version": 1, "support": {"native": false, "reason": "MXFP4 tensors"},
      "sources": [{"kind": "ollama", "repository": "library/gpt-oss", "tag": "20b"}]
    },
    {
      "id": "withheld", "name": "Withheld", "kind": "chat", "state": "hidden", "version": 1,
      "sources": [{"kind": "ollama", "repository": "library/x", "tag": "1"}]
    },
    {
      "id": "kokoro", "ref": "kokoro@v1", "name": "Kokoro", "kind": "text_to_speech",
      "capabilities": {"text_to_speech": true}, "size_bytes": 330000000, "version": 1,
      "sources": [{"kind": "cavsdb", "source": "http://127.0.0.1:8787", "ref": "kokoro@v1"}]
    }
  ]
}
"""

class SourcesCatalogTest {
    @Test
    fun readsCatalogV5() {
        val c = parseCatalog(SOURCES_CATALOG)
        assertEquals(5, c.version)
        assertEquals(42L, c.serial)
        assertEquals(1, c.importerLatest)
        // hidden and unsupported models are never listed, whatever surrounds them
        assertEquals(listOf("qwen3-0.6b", "gemma-3-4b-it", "llama3.2-1b", "kokoro"), c.models.map { it.id })

        val q = c.models[0]
        assertEquals("qwen3-0.6b", q.model)
        assertEquals(listOf(ModelSource.OLLAMA), q.sources)
        assertEquals("Ollama", q.sourceName)
        assertEquals(1, q.catalogVersion)
        assertEquals("v1", q.wantedVersion)
        assertEquals(1, q.importerMin)
        assertEquals("Apache-2.0", q.license?.id)
        assertEquals(522640096L, q.sizeBytes)
        assertTrue(q.sharedWithCode)
        assertFalse(q.retired)
        assertTrue(q.downloadable)

        val g = c.models[1]
        // the first source in order of preference names the publisher
        assertEquals(listOf(ModelSource.HUGGING_FACE, ModelSource.OLLAMA), g.sources)
        assertEquals("Hugging Face", g.sourceName)
        assertTrue(g.needsNewerImporter(1))
        assertFalse(g.needsNewerImporter(2))
        // a runtime that does not say its importer is not held back
        assertFalse(g.needsNewerImporter(null))

        val l = c.models[2]
        assertTrue(l.retired)
        assertFalse(l.downloadable)

        // a model already in CAVS DB form: our own hub, no publisher to name
        val k = c.models[3]
        assertEquals(listOf(ModelSource.CAVSDB), k.sources)
        assertNull(k.sourceName)
        assertEquals("v1", k.wantedVersion)
    }

    @Test
    fun aModelThatAlwaysThinksGetsTheAnswerLengthItsCatalogEntrySays() {
        val c = parseCatalog(
            """
            {"version": 5, "serial": 21, "models": [
              {"id": "lfm2.5-thinking-1.2b", "name": "LFM2.5 1.2B Thinking", "kind": "chat", "version": 1,
               "capabilities": {"text": true, "tools": true, "reasoning": false}, "size_bytes": 733083334,
               "sampling": {"temperature": 0.05, "top_k": 50, "max_tokens": 4096, "repetition_penalty": 1.05, "repeat_last_n": 64},
               "sources": [{"kind": "ollama", "repository": "library/lfm2.5-thinking", "tag": "1.2b"}]},
              {"id": "qwen3-0.6b", "name": "Qwen3 0.6B", "kind": "chat", "version": 1,
               "capabilities": {"text": true}, "sampling": {"temperature": 0.6, "top_p": 0.95, "top_k": 20},
               "sources": [{"kind": "ollama", "repository": "library/qwen3", "tag": "0.6b"}]}
            ]}
            """.trimIndent(),
        )
        val lfm = c.models.single { it.id == "lfm2.5-thinking-1.2b" }
        assertEquals(4096, lfm.defaults.maxTokens)
        // what the chat sends it, unless the user changes it: room to think and then answer
        val config = com.bitlakelab.cavchat.settings.SettingsRepository.defaultConfig(lfm)
        assertEquals(4096, config.maxTokens)
        assertEquals(0.05f, config.temperature)
        assertEquals(50, config.topK)
        // the penalties its publisher prescribes against loops
        assertEquals(1.05f, lfm.defaults.repetitionPenalty)
        assertEquals(64, lfm.defaults.repeatLastN)
        assertEquals(1.05f, config.repetitionPenalty)
        assertEquals(64, config.repeatLastN)
        assertNull(config.presencePenalty)
        assertNull(config.frequencyPenalty)
        // the user cannot change them, so the chat leaves them to the runtime, which applies the entry's
        val asked = com.bitlakelab.cavchat.feature.chat.ChatRequests.request(emptyList(), config, session = null)
        assertNull(asked.repetitionPenalty)
        assertNull(asked.repeatLastN)
        assertEquals(4096, asked.maxTokens)
        // an entry that does not say keeps the app's own length and the runtime's penalties
        val qwen = c.models.single { it.id == "qwen3-0.6b" }
        assertNull(qwen.defaults.maxTokens)
        assertNull(com.bitlakelab.cavchat.settings.SettingsRepository.defaultConfig(qwen).repetitionPenalty)
        assertEquals(1024, com.bitlakelab.cavchat.settings.SettingsRepository.defaultConfig(qwen).maxTokens)
    }

    @Test
    fun servesPublisherAndOfflineCopy() {
        // serve names the source it installs from, and says when it serves the last good copy
        val text = """{"version":5,"serial":3,"offline":true,"importer":1,"models":[
            {"id":"m","name":"M","kind":"chat","version":2,"publisher":"hf","installed_version":1,
             "sources":[{"kind":"ollama"},{"kind":"hf"}]}]}"""
        val c = parseCatalog(text)
        assertTrue(c.offline)
        assertEquals(listOf(ModelSource.HUGGING_FACE, ModelSource.OLLAMA), c.models.single().sources)
        assertEquals("Hugging Face", c.models.single().sourceName)
        assertFalse(parseCatalog(SOURCES_CATALOG).offline)
    }

    @Test
    fun theUnifiedCatalogHasNoSources() {
        val g = parseCatalog(UNIFIED_CATALOG).models[0]
        assertTrue(g.sources.isEmpty())
        assertNull(g.sourceName)
        assertNull(g.catalogVersion)
        assertEquals("v2", g.wantedVersion)
        assertFalse(g.retired)
    }

    @Test
    fun theBackendsSignedEnvelopeIsReadForItsPayload() {
        val envelope = """{"payload":"${Base64.encode(SOURCES_CATALOG.encodeToByteArray())}","signature":"c2ln","key":"d95b26a0"}"""
        val c = parseCatalog(envelope)
        assertEquals(5, c.version)
        assertEquals(4, c.models.size)
    }

    @Test
    fun searchAndFiltersStayQuickOnAMuchLargerCatalog() {
        val entries = (0 until 800).map { i ->
            val base = parseCatalog(SOURCES_CATALOG).models[i % 2]
            base.copy(id = "${base.id}-$i", displayName = "${base.displayName} variant $i", description = "Model number $i of a big catalog")
        }
        val search = ModelSearch(entries)
        val start = TimeSource.Monotonic.markNow()
        var found = 0
        // a user typing, letter by letter, with a filter on and off
        val typed = "gemma variant 79"
        for (n in 1..typed.length) {
            found = search.filter(entries, typed.take(n), emptySet()).size
            search.filter(entries, typed.take(n), setOf(ModelTrait.Vision))
        }
        val elapsed = start.elapsedNow()
        // Gemma's variants 79, 179, 279 … 799 (every word anywhere in the entry)
        assertEquals(entries.count { ModelTrait.search(it, typed) }, found)
        assertTrue(found in 2..40, "found $found")
        assertTrue(elapsed.inWholeMilliseconds < 500, "32 searches over 800 models took $elapsed")
        // the same answers as the plain search
        assertEquals(entries.filter { ModelTrait.search(it, "ollama QWEN") }.map { it.id }, search.filter(entries, "ollama QWEN", emptySet()).map { it.id })
    }
}
