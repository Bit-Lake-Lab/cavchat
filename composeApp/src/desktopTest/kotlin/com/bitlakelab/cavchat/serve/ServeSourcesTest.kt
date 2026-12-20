package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.SOURCES_CATALOG
import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.serve.LaunchedServe
import com.bitlakelab.cavchat.engine.serve.MeshBinary
import com.bitlakelab.cavchat.engine.serve.ServeLauncher
import com.bitlakelab.cavchat.engine.serve.ServeLocator
import com.bitlakelab.cavchat.engine.serve.ServeMeshClient
import com.bitlakelab.cavchat.engine.serve.SseEvent
import com.bitlakelab.cavchat.engine.serve.serveHttpClient
import com.bitlakelab.cavs.mesh.EnsureEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The shared runtime with model sources (cavchat-cloud docs/SOURCES.md §5, §6, §10), and one without. */
class ServeSourcesTest {
    private val folder = Files.createTempDirectory("cavchat-runtime").toFile()
    private val http = serveHttpClient()
    private val serve = FakeServe().also { it.writeState(folder) }
    private val noLaunch = object : ServeLauncher {
        override fun launch(binary: File, args: List<String>, log: File): LaunchedServe = error("no serve should start")
        override fun stop(pid: Long) {}
    }
    // the app's binary is the version of the serve found (an older idle one would be replaced)
    private val locator = ServeLocator(folder, { MeshBinary(File("/x"), "0.7.0", 1) }, http, noLaunch, startTimeout = 2.seconds, poll = 20.milliseconds, log = {})
    private val client = ServeMeshClient(locator, http, pollEvery = 50.milliseconds, upgradeEvery = 10.seconds, reconnectDelay = 50.milliseconds)

    @AfterTest
    fun tearDown() {
        serve.close()
        folder.deleteRecursively()
    }

    private fun withSources() {
        serve.status = """{"api":1,"version":"0.8.0","features":["sources","range-install"],"importer":1,"resident":[],"loading":null,"pulls":[],"streams":0}"""
    }

    @Test
    fun featuresAndImporterFromStatus() = runBlocking {
        // a serve before model sources says neither
        val old = client.runtimeInfo()
        assertTrue(old.features.isEmpty())
        assertNull(old.importer)
        assertTrue(!old.sources)
        withSources()
        val info = client.runtimeInfo()
        assertTrue(info.sources)
        assertEquals(setOf("sources", "range-install"), info.features)
        assertEquals(1, info.importer)
    }

    @Test
    fun theLicenceComesFromServeWhenItHasSources() = runBlocking {
        serve.licenses = mapOf("qwen3-0.6b" to "Apache License\nVersion 2.0")
        // an older serve has no such route: not even asked
        assertNull(client.licenseText("qwen3-0.6b"))
        assertTrue(serve.requests.none { it.path.endsWith("/license") })
        withSources()
        assertEquals("Apache License\nVersion 2.0", client.licenseText("qwen3-0.6b"))
        assertEquals("Bearer ${serve.token}", serve.requests.last { it.path.endsWith("/license") }.auth)
        // a model without one
        assertNull(client.licenseText("gemma-3-4b-it"))
    }

    @Test
    fun theCatalogV5PassesThrough() = runBlocking {
        withSources()
        serve.catalog = SOURCES_CATALOG
        val c = parseCatalog(client.hubCatalog())
        assertEquals(5, c.version)
        assertEquals("Ollama", c.models.first { it.id == "qwen3-0.6b" }.sourceName)
    }

    @Test
    fun catalogV5VersionsAreNumbers() = runBlocking {
        withSources()
        serve.catalog = """{"version":5,"serial":1,"importer":1,"offline":false,"models":[
            {"id":"qwen3-0.6b","name":"Qwen3 0.6B","kind":"chat","version":2,"publisher":"ollama","installed":true,"installed_version":1,"update_available":true}]}"""
        serve.models = listOf(kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive("qwen3-0.6b")); put("version", kotlinx.serialization.json.JsonPrimitive(1))
        })
        assertEquals("1", client.catalog().single().version)
        assertEquals("1", client.installed().single().manifestId)
        assertEquals("v1", com.bitlakelab.cavchat.models.ModelManager.versionOf(client.installed().single()))
    }

    @Test
    fun anInstallReportsEveryStep() = runBlocking {
        withSources()
        serve.pullEvents = listOf(
            "progress" to """{"phase":"resolve","bytes_done":0,"bytes_total":0}""",
            "progress" to """{"phase":"download","bytes_done":50,"bytes_total":100}""",
            "progress" to """{"phase":"download","bytes_done":100,"bytes_total":100}""",
            "progress" to """{"phase":"verify","bytes_done":100,"bytes_total":100}""",
            "progress" to """{"phase":"convert","bytes_done":10,"bytes_total":40}""",
            "progress" to """{"phase":"check","bytes_done":0,"bytes_total":0}""",
            "progress" to """{"phase":"cleanup","bytes_done":0,"bytes_total":0}""",
            "done" to """{"model":"qwen3-0.6b","version":"v1"}""",
        )
        val events = client.ensure("qwen3-0.6b").toList()
        assertEquals(
            listOf("resolve", "fetch", "fetch", "verify", "convert", "check", "cleanup"),
            events.filterIsInstance<EnsureEvent.Progress>().map { it.phase },
        )
        val ready = assertIs<EnsureEvent.Ready>(events.last())
        // the bytes downloaded, not those converted
        assertEquals(100, ready.bytesFetched)
    }

    @Test
    fun aFailedInstallKeepsWhatServeAddsToItsError() = runBlocking {
        withSources()
        serve.pullEvents = listOf(
            "progress" to """{"phase":"resolve","bytes_done":0,"bytes_total":0}""",
            "error" to """{"code":"MESH-E-NO-SPACE","message":"not enough free space","bytes_needed":2254857830,"bytes_free":943718400}""",
        )
        val e = assertFailsWith<InstallFailure> { client.ensure("qwen3-0.6b").toList() }
        assertEquals("MESH-E-NO-SPACE", e.code)
        assertEquals(2254857830, e.bytesNeeded)
        assertEquals(943718400, e.bytesFree)

        serve.pullEvents = listOf("error" to """{"code":"MESH-E-UNSUPPORTED","message":"the engine refuses it","reason":"MXFP4 tensors"}""")
        assertEquals("MXFP4 tensors", assertFailsWith<InstallFailure> { client.ensure("gpt-oss-20b").toList() }.reason)
    }

    @Test
    fun anotherAppsFailedInstallKeepsItsDetailsToo() {
        val ev = client.event(SseEvent("pull_error", """{"model":"qwen3-0.6b","code":"MESH-E-NO-SPACE","message":"full","bytes_needed":5,"bytes_free":1}"""))
        assertEquals(RuntimeEvent.PullError("qwen3-0.6b", "MESH-E-NO-SPACE", "full", 5, 1, null), ev)
        val pull = client.event(SseEvent("pull", """{"model":"qwen3-0.6b","phase":"convert","bytes_done":1,"bytes_total":2}"""))
        assertEquals(RuntimeEvent.Pull("qwen3-0.6b", "convert", 1, 2), pull)
    }
}
