package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.catalog.DeviceFit
import com.bitlakelab.iagallery.catalog.formatBytes
import com.bitlakelab.iagallery.catalog.parseCatalog
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.settings.Accelerator
import com.bitlakelab.iagallery.settings.AppSettings
import com.bitlakelab.iagallery.settings.EngineMode
import com.bitlakelab.iagallery.settings.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SAMPLE = """
{
  "schema": 1,
  "source": "https://models.example/r/gallery",
  "models": [{
    "id": "gemma-4-e4b-it",
    "displayName": "Gemma 4 E4B",
    "description": "...",
    "model": "gemma-4-e4b-it@latest",
    "bytes": 0,
    "minRamGb": 12,
    "tasks": ["llm_chat", "llm_prompt_lab", "llm_agent_chat", "llm_ask_image", "llm_ask_audio"],
    "capabilities": ["text", "image", "audio", "tools", "thinking"],
    "defaults": {"topK": 64, "topP": 0.95, "temperature": 1.0, "maxTokens": 4000,
                 "maxContext": 32000, "devices": ["gpu", "cpu"]},
    "license": {"id": "gemma", "url": "https://ai.google.dev/gemma/terms", "mustAccept": true},
    "origin": {"repo": "google/gemma-4-E4B-it", "revision": "abc"},
    "status": "ready",
    "somethingNew": {"ignored": true}
  }, {
    "id": "pending-one", "displayName": "Pending", "model": "pending@latest", "status": "pending"
  }]
}
"""

class CatalogTest {
    @Test
    fun parsesTheContractExample() {
        val c = parseCatalog(SAMPLE)
        assertEquals(2, c.models.size)
        val g = c.models[0]
        assertEquals("gemma-4-e4b-it@latest", g.model)
        assertEquals(12.0, g.minRamGb)
        assertTrue(g.supports("llm_ask_audio"))
        assertTrue(g.has("thinking"))
        assertEquals(64, g.defaults.topK)
        assertEquals(true, g.license?.mustAccept)
        assertTrue(g.downloadable)
        assertFalse(c.models[1].downloadable)
        // "gpu" first in the catalog is where it can run: the runtime picks the faster device
        assertEquals(Accelerator.Auto, SettingsRepository.defaultConfig(g).accelerator)
        val cpuOnly = g.copy(defaults = g.defaults.copy(devices = listOf("cpu")))
        assertEquals(Accelerator.Cpu, SettingsRepository.defaultConfig(cpuOnly).accelerator)
    }

    @Test
    fun deviceFit() {
        val e = CatalogEntry(id = "x", displayName = "x", model = "x", minRamGb = 12.0)
        val gib = 1024L * 1024 * 1024
        assertIs<DeviceFit.Result.TooLittleRam>(DeviceFit.check(e, 8 * gib))
        assertEquals(DeviceFit.Result.Fits, DeviceFit.check(e, 16 * gib))
        // an "12 GB" device reports a little less
        assertEquals(DeviceFit.Result.Fits, DeviceFit.check(e, (11.4 * gib).toLong()))
        assertEquals(DeviceFit.Result.Unknown, DeviceFit.check(e, 0))
        assertEquals(DeviceFit.Result.Fits, DeviceFit.check(e.copy(minRamGb = null), 1))
        assertNull(DeviceFit.describe(DeviceFit.Result.Fits))
    }

    @Test
    fun formatsSizes() {
        assertEquals("—", formatBytes(0))
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("3.4 GB", formatBytes(3659530240))
    }

    @Test
    fun catalogUrlDefaultsToTheSource() {
        assertEquals("http://h:1/v1/objects/data?ns=files&key=catalog.json", SettingsRepository.effectiveCatalogUrl(AppSettings(sourceUrl = "http://h:1/"), "http://d"))
        assertEquals("http://d/v1/objects/data?ns=files&key=catalog.json", SettingsRepository.effectiveCatalogUrl(AppSettings(), "http://d"))
        assertEquals("http://c", SettingsRepository.effectiveCatalogUrl(AppSettings(catalogUrl = "http://c"), "http://d"))
    }

    @Test
    fun loadsBundledThenRefreshesFromTheSource() = runTest {
        val platform = TestPlatform()
        val settings = SettingsRepository(platform)
        settings.update { it.copy(engineMode = EngineMode.Demo, sourceUrl = "http://src") }
        val engines = EngineManager(settings, platform, backgroundScope)
        var asked: String? = null
        val http = HttpClient(MockEngine { req ->
            asked = req.url.toString()
            respond(SAMPLE, HttpStatusCode.OK)
        })
        val bundled = """{"schema":1,"models":[{"id":"a","displayName":"A","model":"a@1","tasks":["llm_chat"]}]}"""
        val repo = CatalogRepository(settings, platform, engines, http, { bundled }, backgroundScope)
        repo.load()
        assertEquals(listOf("a"), repo.catalog.value.models.map { it.id })

        val r = repo.refresh()
        assertIs<CatalogRepository.RefreshState.Done>(r)
        assertEquals("http://src/v1/objects/data?ns=files&key=catalog.json", asked)
        assertEquals(listOf("gemma-4-e4b-it", "pending-one"), repo.catalog.value.models.map { it.id })
        assertEquals(1, repo.forTask("llm_chat").size)

        // the refreshed copy survives a restart
        val again = CatalogRepository(settings, platform, engines, http, { bundled }, backgroundScope)
        again.load()
        assertEquals(2, again.catalog.value.models.size)
        again.resetToBundled()
        assertEquals(listOf("a"), again.catalog.value.models.map { it.id })
    }

    @Test
    fun aFailedRefreshKeepsTheCatalog() = runTest {
        val platform = TestPlatform()
        val settings = SettingsRepository(platform)
        settings.update { it.copy(engineMode = EngineMode.Demo) }
        val engines = EngineManager(settings, platform, backgroundScope)
        val http = HttpClient(MockEngine { respond("nope", HttpStatusCode.NotFound) })
        val bundled = """{"schema":1,"models":[{"id":"a","displayName":"A","model":"a@1"}]}"""
        val repo = CatalogRepository(settings, platform, engines, http, { bundled }, backgroundScope)
        repo.load()
        assertIs<CatalogRepository.RefreshState.Failed>(repo.refresh())
        assertEquals(listOf("a"), repo.catalog.value.models.map { it.id })
    }

    @Test
    fun importedModelsJoinTheCatalog() = runTest {
        val platform = TestPlatform()
        val settings = SettingsRepository(platform)
        val engines = EngineManager(settings, platform, backgroundScope)
        val repo = CatalogRepository(settings, platform, engines, HttpClient(MockEngine { respond("") }),
            { """{"models":[]}""" }, backgroundScope)
        repo.load()
        settings.update { it.copy(importedModels = listOf(CatalogEntry(id = "mine", displayName = "Mine", model = "mine@v1", imported = true))) }
        testScheduler.runCurrent()
        assertEquals(listOf("mine"), repo.catalog.value.models.map { it.id })
    }
}
