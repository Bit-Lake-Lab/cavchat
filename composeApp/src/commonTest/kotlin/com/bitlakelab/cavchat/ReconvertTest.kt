package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.UnifiedCatalog
import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.engine.InstallErrors
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.LocalRuntimeEvents
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.RuntimeInfo
import com.bitlakelab.cavchat.engine.reported
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Catalog v5 as a runtime with importer 2 passes it on (SOURCES.md §6): Qwen3 0.6B is installed at
 * version 1, converted by importer 1, and the entry's `importer_min` is 2, so the runtime marks it
 * `reconvert` (and version 2 is out), converted again from the store (`reconvert_bytes` 0). SmolLM2's
 * copy is older than `importer_latest` but meets its `importer_min` of 1: it loads as it is.
 */
private val RECONVERT_CATALOG = """
{
  "version": 5, "serial": 60, "importer_latest": 2, "importer": 2,
  "features": ["sources", "range-install", "ollama-tensors", "ollama-quant"],
  "models": [
    {
      "id": "qwen3-0.6b", "name": "Qwen3 0.6B", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 522640096, "version": 2, "importer_min": 2, "missing_features": [],
      "sources": [{"kind": "ollama", "repository": "library/qwen3", "tag": "0.6b", "layers": {"model": {"digest": "sha256:7f40", "size": 522640096}}}],
      "convert": {"type": "keep"}, "installed": true, "installed_version": 1, "update_available": true, "update_bytes": 1000,
      "reconvert": true, "reconvert_bytes": 0
    },
    {
      "id": "smollm2-135m", "name": "SmolLM2 135M", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 138000000, "version": 1, "importer_min": 1, "missing_features": [],
      "sources": [{"kind": "hf", "repo": "o/r", "revision": "0123456789abcdef0123456789abcdef01234567",
                   "files": [{"path": "m.gguf", "role": "model", "sha256": "ab", "size": 138000000}]}],
      "convert": {"type": "keep"}, "installed": true, "installed_version": 1, "update_available": false
    }
  ]
}
"""

/**
 * [RECONVERT_CATALOG] where both copies are converted (quantized), so converting them again downloads
 * their files again, as the runtime counts it (`reconvert_bytes`): Qwen3 at version 1 (version 2 is
 * out), SmolLM2 at the catalog's version, both marked `reconvert`.
 */
private val QUANTIZED_CATALOG = RECONVERT_CATALOG
    .replaceFirst("\"convert\": {\"type\": \"keep\"}, \"installed\": true, \"installed_version\": 1, \"update_available\": true",
        "\"convert\": {\"type\": \"Q4_K_M\"}, \"installed\": true, \"installed_version\": 1, \"update_available\": true")
    .replace("\"reconvert\": true, \"reconvert_bytes\": 0", "\"reconvert\": true, \"reconvert_bytes\": 522640096")
    .replace("\"convert\": {\"type\": \"keep\"}, \"installed\": true, \"installed_version\": 1, \"update_available\": false",
        "\"convert\": {\"type\": \"Q8_0\"}, \"installed\": true, \"installed_version\": 1, \"update_available\": false, \"reconvert\": true, \"reconvert_bytes\": 138000000")

/** [catalog] as a runtime passed it on before a copy fell behind: nothing marked `reconvert`. */
private fun unmarked(catalog: String) = catalog.replace(Regex(""",\s*"reconvert": true, "reconvert_bytes": \d+"""), "")

/**
 * A runtime with importer 2 that passes on [catalog], with both models installed at version 1. An
 * ensure with [EnsureArgs.RECONVERT] converts again (phase `convert`, nothing downloaded) at the
 * version installed; a [quantizing] conversion downloads its version's sources again first. With
 * [refuseLoad], a chat on Qwen3 fails `MESH-E-RECONVERT` until it was converted again ([always]:
 * even after).
 */
private class ReconvertRuntime(
    /** What it passes on now: a test moves it on, as a runtime reading a newer catalog does. */
    var catalog: String = RECONVERT_CATALOG,
    private val refuseLoad: Boolean = false,
    private val always: Boolean = false,
    private val quantizing: Boolean = false,
) : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    /** As `cavs-mesh serve`: the first message loads the model, and is what is refused. */
    override val ensureLoads = false
    private val demo = FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1)
    val info = RuntimeInfo(setOf("sources", "range-install", "ollama-tensors", "ollama-quant"), importer = 2)
    val ensured = mutableListOf<Pair<String, EnsureOptions>>()
    var reconverted = false
    var installedNow = listOf(InstalledModel("qwen3-0.6b", "1", 600, false), InstalledModel("smollm2-135m", "1", 140, false))
    val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)

    override suspend fun runtimeInfo() = info
    override suspend fun hubCatalog() = catalog
    override suspend fun installed() = installedNow
    override fun events(): Flow<RuntimeEvent> = other.onSubscription {
        emit(RuntimeEvent.Installed(installedNow))
        emit(RuntimeEvent.Status(emptyList(), null))
    }

    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow {
        ensured += model to options
        if (EnsureArgs.RECONVERT in options.engineArgs) {
            // a conversion takes a while: the app sees each step
            if (quantizing) {
                emit(EnsureEvent.Progress("download", 0, 522_640_096))
                delay(10)
                emit(EnsureEvent.Progress("download", 522_640_096, 522_640_096))
                delay(10)
            }
            emit(EnsureEvent.Progress("convert", 0, 522_640_096))
            delay(10)
            emit(EnsureEvent.Progress("convert", 522_640_096, 522_640_096))
            delay(10)
            reconverted = true
        } else {
            emit(EnsureEvent.Progress("resolve", 0, 0))
            emit(EnsureEvent.Progress("load", 0, 1))
        }
        emit(EnsureEvent.Ready(model, "1", 0, false, "fake"))
    }

    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> =
        if (refuseLoad && model == "qwen3-0.6b" && (always || !reconverted)) {
            flow { throw CavsMeshException(InstallErrors.RECONVERT, "qwen3-0.6b was converted by importer 1; this version needs importer 2") }
        } else {
            demo.chatStream(model, request)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReconvertTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun theRuntimeSaysWhichCopiesToConvertAgainAndWhatThatDownloads() {
        assertEquals(2, parseCatalog(RECONVERT_CATALOG).importerLatest)
        assertEquals(mapOf("qwen3-0.6b" to 0L), UnifiedCatalog.reconvertBytesIn(RECONVERT_CATALOG))
        assertEquals(
            mapOf("qwen3-0.6b" to 522_640_096L, "smollm2-135m" to 138_000_000L),
            UnifiedCatalog.reconvertBytesIn(QUANTIZED_CATALOG),
        )
        assertEquals(emptyMap(), UnifiedCatalog.reconvertBytesIn(unmarked(QUANTIZED_CATALOG)))
        // marked, with no size said
        assertEquals(mapOf("a" to null), UnifiedCatalog.reconvertBytesIn("""{"version": 5, "models": [{"id": "a", "reconvert": true}]}"""))
        assertEquals(emptyMap(), UnifiedCatalog.reconvertBytesIn("""{"version": 5, "models": [{"id": "a", "reconvert": false}]}"""))
        assertEquals(emptyMap(), UnifiedCatalog.reconvertBytesIn("not json"))
    }

    @Test
    fun aCopyOlderThanTheLatestImporterThatMeetsTheMinimumLoadsAsItIs() = runTest {
        val runtime = ReconvertRuntime()
        val app = TestApp(backgroundScope, catalogJson = RECONVERT_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val smol = app.catalog.entry("smollm2-135m")!!
        assertFalse(app.models.needsReconvert(smol))
        val events = app.models.prepare(smol).toList()
        val (_, options) = runtime.ensured.single()
        assertFalse(EnsureArgs.RECONVERT in options.engineArgs)
        assertFalse(options.update || EnsureArgs.UPDATE in options.engineArgs)
        assertTrue(events.none { it is EnsureEvent.Progress && it.phase == "convert" })
        assertFalse(runtime.reconverted)
    }

    @Test
    fun aCopyTheRuntimeMarksIsConvertedAgainAtTheVersionInstalled() = runTest {
        val runtime = ReconvertRuntime()
        val app = TestApp(backgroundScope, catalogJson = RECONVERT_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        assertTrue(app.models.needsReconvert(qwen))
        // the update is still offered: converting again is not updating
        app.models.updates.first { "qwen3-0.6b" in it }

        // the conversion shows as progress, as an install's would
        val converting = backgroundScope.async {
            app.models.status.first { (it["qwen3-0.6b"] as? ModelStatus.Downloading)?.phase == "convert" }
        }
        testScheduler.runCurrent()
        val events = app.models.prepare(qwen).toList()
        converting.await()
        val (model, options) = runtime.ensured.single()
        assertEquals("qwen3-0.6b", model)
        assertTrue(EnsureArgs.RECONVERT in options.engineArgs)
        assertFalse(options.update || EnsureArgs.UPDATE in options.engineArgs)
        assertTrue(events.any { it is EnsureEvent.Progress && it.phase == "convert" })
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }

        // done: it is not converted again, and version 2 is still an update
        assertFalse(app.models.needsReconvert(qwen))
        app.models.updates.first { "qwen3-0.6b" in it }
        assertEquals(setOf("qwen3-0.6b"), app.catalog.runtimeUpdates.value)
        app.models.prepare(qwen).toList()
        assertFalse(EnsureArgs.RECONVERT in runtime.ensured.last().second.engineArgs)
    }

    @Test
    fun aQuantizingConversionShowsItsDownloadThenTheConversion() = runTest {
        val runtime = ReconvertRuntime(quantizing = true)
        val app = TestApp(backgroundScope, catalogJson = RECONVERT_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        val phases = mutableListOf<String>()
        backgroundScope.launch {
            app.models.status.collect { s -> (s["qwen3-0.6b"] as? ModelStatus.Downloading)?.phase?.let { if (phases.lastOrNull() != it) phases += it } }
        }
        testScheduler.runCurrent()
        app.models.prepare(qwen).toList()
        assertEquals(listOf("fetch", "convert"), phases)
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        assertFalse(app.models.needsReconvert(qwen))
        assertTrue(runtime.ensured.single().second.engineArgs.containsKey(EnsureArgs.RECONVERT))
    }

    @Test
    fun aPullThatKeptTheVersionInstalledKeepsItsUpdate() = runTest {
        val runtime = ReconvertRuntime()
        val app = TestApp(backgroundScope, catalogJson = RECONVERT_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        assertTrue(ModelManager.keptVersion(qwen, "v1"))
        assertTrue(ModelManager.keptVersion(qwen, "1"))
        assertFalse(ModelManager.keptVersion(qwen, "v2"))
        // an embedded runtime's manifest id, or nothing, says nothing about the version
        assertFalse(ModelManager.keptVersion(qwen, "f2ad6b5399b2"))
        assertFalse(ModelManager.keptVersion(qwen, null))

        // another app converted it again (serve reports the version it kept): the update stays
        runtime.other.subscriptionCount.first { it > 0 }
        runtime.other.emit(RuntimeEvent.Pull("qwen3-0.6b", "convert", 1, 2))
        runtime.other.emit(RuntimeEvent.PullDone("qwen3-0.6b", "v1"))
        app.catalog.runtimeReconverts.first { it.isEmpty() }
        assertFalse(app.models.needsReconvert(qwen))
        assertEquals(setOf("qwen3-0.6b"), app.catalog.runtimeUpdates.value)

        // and an update installs the catalog's version, converted by this importer
        runtime.other.emit(RuntimeEvent.PullDone("qwen3-0.6b", "v2"))
        app.models.updates.first { it.isEmpty() }
    }

    @Test
    fun anUpdateConvertsAsItInstallsAndIsNotAskedToConvertAgain() = runTest {
        val runtime = ReconvertRuntime()
        val app = TestApp(backgroundScope, catalogJson = RECONVERT_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        app.models.update(qwen)
        app.models.status.first { s -> runtime.ensured.isNotEmpty() && s["qwen3-0.6b"] is ModelStatus.Installed }
        val (_, options) = runtime.ensured.single()
        assertTrue(options.update || EnsureArgs.UPDATE in options.engineArgs)
        assertFalse(EnsureArgs.RECONVERT in options.engineArgs)
    }

    @Test
    fun aLoadTheRuntimeRefusesUntilConvertedAgainConvertsAndAnswers() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        // the app read the catalog before the copy fell behind; the runtime reads a newer one: the
        // load says it, and what the runtime says now is that it converts from the store
        val runtime = ReconvertRuntime(unmarked(RECONVERT_CATALOG), refuseLoad = true)
        val app = TestApp(backgroundScope, catalogJson = runtime.catalog, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        assertFalse(app.models.needsReconvert(app.catalog.entry("qwen3-0.6b")!!))
        runtime.catalog = RECONVERT_CATALOG
        val vm = ChatViewModel(ChatFeatures.aiChat, "qwen3-0.6b", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform))
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }

        vm.send("Hello there")
        vm.busy.first { !it }
        val messages = vm.conversation.value.messages
        assertEquals(listOf(MessageRole.User, MessageRole.Assistant), messages.map { it.role })
        assertNull(messages.last().error)
        assertTrue(runtime.reconverted)
        assertTrue(runtime.ensured.any { EnsureArgs.RECONVERT in it.second.engineArgs })
    }

    @Test
    fun aLoadStillRefusedAfterConvertingAgainSaysSoOnce() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val runtime = ReconvertRuntime(refuseLoad = true, always = true)
        val app = TestApp(backgroundScope, catalogJson = RECONVERT_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val vm = ChatViewModel(ChatFeatures.aiChat, "qwen3-0.6b", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform))
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }

        vm.send("Hello there")
        vm.busy.first { !it }
        // the runtime's own words, with its code
        val error = vm.conversation.value.messages.last().error
        assertTrue(error != null && InstallErrors.RECONVERT in error, error)
        // converted when the host made it ready, then once more after the refusal: no loop
        assertEquals(2, runtime.ensured.count { EnsureArgs.RECONVERT in it.second.engineArgs })
    }

    @Test
    fun aConversionThatDownloadsWaitsForTheUser() = runTest {
        val runtime = ReconvertRuntime(QUANTIZED_CATALOG, quantizing = true)
        val app = TestApp(backgroundScope, catalogJson = QUANTIZED_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        val smol = app.catalog.entry("smollm2-135m")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed && it["smollm2-135m"] is ModelStatus.Installed }
        assertTrue(app.models.asksToReconvert(qwen))
        app.models.reconverts.first { it == setOf("qwen3-0.6b", "smollm2-135m") }
        // what the runtime counts, for the version installed whichever it is
        assertEquals(138_000_000L, app.models.reconvertBytes(smol))
        assertEquals(522_640_096L, app.models.reconvertBytes(qwen))

        // opened: nothing is asked of the runtime, and the host waits for the user
        val host = ModelHost(listOf("llm_chat"), null, app.models, app.catalog, app.settings, backgroundScope)
        host.select("smollm2-135m")
        host.readiness.first { it is ModelHost.Readiness.NeedsReconvert }
        assertTrue(assertFailsWith<InstallFailure> { app.models.prepare(smol).toList() }.code == InstallErrors.RECONVERT)
        assertTrue(runtime.ensured.isEmpty())

        // the user starts it: its download, then the conversion, then it loads
        app.models.reconvert(smol)
        host.readiness.first { it is ModelHost.Readiness.Ready }
        val (model, options) = runtime.ensured.first()
        assertEquals("smollm2-135m", model)
        assertTrue(EnsureArgs.RECONVERT in options.engineArgs)
        assertFalse(app.models.needsReconvert(smol))
        // the other copy still waits
        assertTrue(app.models.asksToReconvert(qwen))
    }

    @Test
    fun whatTheRuntimeSaysAConversionDownloadsDecidesWhoStartsIt() = runTest {
        // kept as it is, yet the runtime downloads it again (Ollama's one file per tensor, say): its
        // count decides, not how the catalog converts it
        val downloads = RECONVERT_CATALOG.replace("\"reconvert_bytes\": 0", "\"reconvert_bytes\": 17")
        val runtime = ReconvertRuntime(downloads, quantizing = true)
        val app = TestApp(backgroundScope, catalogJson = downloads, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        assertTrue(app.models.asksToReconvert(qwen))
        assertEquals(17L, app.models.reconvertBytes(qwen))
        app.models.reconverts.first { "qwen3-0.6b" in it }
        assertTrue(assertFailsWith<InstallFailure> { app.models.prepare(qwen).toList() }.code == InstallErrors.RECONVERT)
        assertTrue(runtime.ensured.isEmpty())

        // marked with no count: the user is asked, with no size
        runtime.catalog = RECONVERT_CATALOG.replace(", \"reconvert_bytes\": 0", "")
        app.catalog.refresh()
        assertTrue(app.models.asksToReconvert(qwen))
        assertEquals(0L, app.models.reconvertBytes(qwen))
        assertTrue(assertFailsWith<InstallFailure> { app.models.prepare(qwen).toList() }.code == InstallErrors.RECONVERT)
        assertTrue(runtime.ensured.isEmpty())

        // 0: converted again by itself
        runtime.catalog = RECONVERT_CATALOG
        app.catalog.refresh()
        assertFalse(app.models.asksToReconvert(qwen))
        app.models.reconverts.first { it.isEmpty() }
    }

    @Test
    fun aLoadRefusedUntilAConversionThatDownloadsWaitsForTheUser() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        // a catalog not marked yet: the load says it; the runtime, read again, says what it downloads
        val runtime = ReconvertRuntime(unmarked(QUANTIZED_CATALOG), refuseLoad = true, quantizing = true)
        val app = TestApp(backgroundScope, catalogJson = runtime.catalog, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        assertFalse(app.models.needsReconvert(qwen))
        runtime.catalog = QUANTIZED_CATALOG
        val vm = ChatViewModel(ChatFeatures.aiChat, "qwen3-0.6b", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform))
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }

        vm.send("Hello there")
        vm.busy.first { !it }
        // nothing downloaded without asking: the answer fails, and the model waits for the user
        assertTrue(vm.conversation.value.messages.last().error != null)
        assertTrue(runtime.ensured.none { EnsureArgs.RECONVERT in it.second.engineArgs })
        assertTrue(app.models.asksToReconvert(qwen))
        assertEquals(522_640_096L, app.models.reconvertBytes(qwen))
        vm.host.readiness.first { it is ModelHost.Readiness.NeedsReconvert }
    }

    @Test
    fun aRefusalTheRuntimesCatalogDoesNotExplainIsTheUsersToStart() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        // the load is refused, but the runtime's catalog, read again, still marks nothing
        val runtime = ReconvertRuntime(unmarked(RECONVERT_CATALOG), refuseLoad = true)
        val app = TestApp(backgroundScope, catalogJson = runtime.catalog, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        val vm = ChatViewModel(ChatFeatures.aiChat, "qwen3-0.6b", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform))
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }

        vm.send("Hello there")
        vm.busy.first { !it }
        // what it downloads is not known: nothing is started without the user
        assertTrue(vm.conversation.value.messages.last().error != null)
        assertTrue(runtime.ensured.none { EnsureArgs.RECONVERT in it.second.engineArgs })
        assertTrue(app.models.asksToReconvert(qwen))
        assertEquals(0L, app.models.reconvertBytes(qwen))
    }

    @Test
    fun aMakingReadyTheRuntimeRefusesConvertsAgainWhenThatDownloadsNothing() = runTest {
        // the phone's runtime refuses before its own ensure (SdkMeshClient), the app's catalog older
        val inner = ReconvertRuntime(unmarked(RECONVERT_CATALOG))
        val refusing = object : MeshClient by inner {
            override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> =
                if (EnsureArgs.RECONVERT in options.engineArgs) inner.ensure(model, options)
                else flow { throw CavsMeshException(InstallErrors.RECONVERT, "$model has to be converted again before it loads") }
        }
        val app = TestApp(backgroundScope, catalogJson = inner.catalog, runtime = { refusing }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        inner.catalog = RECONVERT_CATALOG
        val events = app.models.prepare(qwen).toList()
        assertTrue(events.last() is EnsureEvent.Ready)
        assertTrue(events.any { it is EnsureEvent.Progress && it.phase == "convert" })
        assertTrue(inner.reconverted)
        assertFalse(app.models.needsReconvert(qwen))
    }

    @Test
    fun anEmbeddedRuntimeConvertingAgainReportsNoInstall() = runTest {
        val local = LocalRuntimeEvents { emptyList() }
        val got = mutableListOf<RuntimeEvent>()
        backgroundScope.launch { local.stream().collect { got += it } }
        testScheduler.runCurrent()
        val steps = listOf(EnsureEvent.Progress("convert", 1, 2), EnsureEvent.Ready("m", "f2ad", 0, false, "fake"))
        flowOf(*steps.toTypedArray()).reported("m", local, keepsVersion = true).toList()
        testScheduler.runCurrent()
        assertTrue(got.any { it is RuntimeEvent.Pull && it.phase == "convert" })
        assertTrue(got.none { it is RuntimeEvent.PullDone })
        // an install does
        flowOf(*steps.toTypedArray()).reported("m", local).toList()
        testScheduler.runCurrent()
        assertTrue(got.any { it is RuntimeEvent.PullDone })
    }
}
