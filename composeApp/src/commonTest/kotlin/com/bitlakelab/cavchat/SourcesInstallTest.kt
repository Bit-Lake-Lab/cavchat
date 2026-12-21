package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.InstallErrors
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.InstallPhase
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.RuntimeInfo
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.ui.models.progressText
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A runtime with model sources: installs go through download, verify, convert, check and cleanup,
 * and fail with SOURCES.md §10's codes. Each install waits for [release] once it has downloaded
 * half, so a test can look at it, close the app, or let it end.
 */
private class SourcesRuntime(
    private val failWith: Throwable? = null,
    val info: RuntimeInfo = RuntimeInfo(setOf(RuntimeInfo.SOURCES), importer = 1),
) : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    var installedNow = listOf<InstalledModel>()
    val pulls = mutableListOf<String>()
    var release = CompletableDeferred<Unit>()
    val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)

    override suspend fun runtimeInfo() = info
    override suspend fun licenseText(model: String) = if (model == "qwen3-0.6b") "Apache License\nVersion 2.0" else null
    override suspend fun installed() = installedNow
    override fun events(): Flow<RuntimeEvent> = other.onSubscription {
        emit(RuntimeEvent.Installed(installedNow))
        emit(RuntimeEvent.Status(emptyList(), null))
    }

    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow {
        pulls += model
        emit(EnsureEvent.Progress("resolve", 0, 0))
        emit(EnsureEvent.Progress("download", 50, 100))
        release.await()
        failWith?.let { throw it }
        emit(EnsureEvent.Progress("download", 100, 100))
        emit(EnsureEvent.Progress("verify", 0, 0))
        emit(EnsureEvent.Progress("convert", 0, 0))
        emit(EnsureEvent.Progress("check", 0, 0))
        emit(EnsureEvent.Progress("cleanup", 0, 0))
        installedNow = installedNow + InstalledModel(model, "1", 600, false)
        emit(EnsureEvent.Ready(model, "1", 100, false, "fake"))
    }
}

class SourcesInstallTest {
    @Test
    fun phasesFromEveryRuntimeReadTheSame() {
        assertEquals(InstallPhase.FETCH, InstallPhase.normalize("download"))
        assertEquals(InstallPhase.FETCH, InstallPhase.normalize("downloading"))
        assertEquals(InstallPhase.FETCH, InstallPhase.normalize("fetch"))
        assertEquals(InstallPhase.MATERIALIZE, InstallPhase.normalize("ready"))
        assertEquals(InstallPhase.RESOLVE, InstallPhase.normalize(null))
        assertEquals(InstallPhase.CONVERT, InstallPhase.normalize("convert"))
        assertEquals("Converting", InstallPhase.label("convert"))
        assertEquals("Cleaning up", InstallPhase.label("cleanup"))
        assertEquals(3 to 4, InstallPhase.step("convert"))
        assertNull(InstallPhase.step("cleanup"))
    }

    @Test
    fun progressSaysTheStepAndThePublisher() {
        val c = com.bitlakelab.cavchat.catalog.parseCatalog(SOURCES_CATALOG)
        val qwen = c.models.first { it.id == "qwen3-0.6b" }
        val gemma = c.models.first { it.id == "gemma-3-4b-it" }
        assertEquals(
            "Step 1 of 4 · Downloading from Ollama · 50 MB of 100 MB",
            progressText(ModelStatus.Downloading("fetch", 50L shl 20, 100L shl 20), qwen),
        )
        assertEquals("Step 1 of 4 · Downloading from Hugging Face", progressText(ModelStatus.Downloading("fetch", 0, 0), gemma))
        assertEquals("Step 3 of 4 · Converting", progressText(ModelStatus.Downloading("convert", 0, 0), qwen))
        assertEquals("Cleaning up", progressText(ModelStatus.Downloading("cleanup", 0, 0), qwen))
        // a hub model: no steps, no publisher
        val hub = com.bitlakelab.cavchat.catalog.parseCatalog(UNIFIED_CATALOG).models[0]
        assertEquals("Downloading · 1 MB of 2 MB", progressText(ModelStatus.Downloading("fetch", 1L shl 20, 2L shl 20), hub))
    }

    @Test
    fun everyErrorInPlainWords() {
        val qwen = com.bitlakelab.cavchat.catalog.parseCatalog(SOURCES_CATALOG).models[0]
        val space = InstallErrors.describe(InstallErrors.NO_SPACE, "no space", qwen, bytesNeeded = 2_254_857_830, bytesFree = 943_718_400)
        assertEquals("Not enough free space: installing it needs 2.1 GB free, and 900 MB is free. Free some space and try again.", space.text)
        assertEquals(InstallErrors.Action.Retry, space.action)
        // a runtime that only says it in its message
        assertTrue(InstallErrors.describe(InstallErrors.NO_SPACE, "needs 2254857830 bytes", qwen).text.contains("2.1 GB"))
        assertTrue(InstallErrors.describe(InstallErrors.NO_SPACE, "full", qwen).text.startsWith("Not enough free space on this device"))

        assertTrue(InstallErrors.describe(InstallErrors.SOURCE_UNREACHABLE, "timeout", qwen).text.startsWith("Could not reach Ollama."))
        assertEquals(InstallErrors.Action.None, InstallErrors.describe(InstallErrors.SOURCE_GONE, "404", qwen).action)
        assertTrue(InstallErrors.describe(InstallErrors.SOURCE_GONE, "404", qwen).text.startsWith("Ollama no longer has this version"))
        assertTrue(InstallErrors.describe(InstallErrors.DIGEST, "sha256 differs", qwen).text.contains("deleted"))
        assertTrue(InstallErrors.describe(InstallErrors.CONVERT_MISMATCH, "id differs", qwen).text.contains("removed"))
        assertEquals(InstallErrors.Action.UpdateApp, InstallErrors.describe(InstallErrors.ENGINE_TOO_OLD, "importer 1 < 2", qwen).action)
        assertEquals(InstallErrors.Action.UpdateApp, InstallErrors.describe(InstallErrors.FORMAT_NEWER, "format 3", qwen).action)
        val unsupported = InstallErrors.describe(InstallErrors.UNSUPPORTED, "refused", qwen, reason = "MXFP4 tensors")
        assertEquals("This model does not run on this device: MXFP4 tensors.", unsupported.text)
        assertEquals(InstallErrors.Action.None, unsupported.action)
        assertTrue(InstallErrors.describe(InstallErrors.CATALOG_SIGNATURE, "bad", qwen).text.contains("verified"))
        assertTrue(InstallErrors.describe(InstallErrors.CATALOG_ROLLBACK, "old", qwen).text.contains("older"))
        // the SDK: a §10 code inside a broader one, with the bytes in its words
        val sdk = InstallErrors.describe(CavsMeshException("MESH-E-INTERNAL", "install: MESH-E-NO-SPACE: needs 2254857830 bytes free, 943718400 available"), qwen)
        assertEquals("Not enough free space: installing it needs 2.1 GB free, and 900 MB is free. Free some space and try again.", sdk.text)
        assertEquals("This model does not run on this device: MXFP4 tensors.",
            InstallErrors.describe(CavsMeshException("MESH-E-INTERNAL", "MESH-E-UNSUPPORTED: MXFP4 tensors"), qwen).text)
        assertEquals(InstallErrors.SOURCE_GONE, InstallErrors.codeOf("internal_error", "MESH-E-SOURCE-GONE: 404 on sha256:ab"))
        assertEquals(InstallErrors.Action.None, InstallErrors.describe(InstallErrors.MODEL_RETIRED, "retired", qwen).action)
        // a code the app does not know keeps the runtime's words
        assertEquals("it broke (MESH-E-NEW)", InstallErrors.describe("MESH-E-NEW", "it broke", qwen).text)
        assertEquals("Could not reach the model source. Check the connection and try again: the download goes on from where it stopped.",
            InstallErrors.describe(CavsMeshException("source_unreachable", "the hub does not answer")).text)
    }

    @Test
    fun anInstallShowsItsStepsAndEnds() = runTest {
        val runtime = SourcesRuntime()
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.download(qwen)
        val s = app.models.status.first { (it["qwen3-0.6b"] as? ModelStatus.Downloading)?.phase == "fetch" }["qwen3-0.6b"] as ModelStatus.Downloading
        assertEquals(0.5f, s.fraction)
        assertEquals(listOf("qwen3-0.6b"), app.settings.settings.value.pendingInstalls)
        runtime.release.complete(Unit)
        val done = app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }["qwen3-0.6b"] as ModelStatus.Installed
        // catalog v5's versions are numbers; the app compares them as the runtime's `v1`
        assertEquals("v1", done.version)
        app.settings.settings.first { it.pendingInstalls.isEmpty() }
        assertFalse(app.models.updateAvailable(qwen))
        assertEquals("Apache License\nVersion 2.0", app.models.licenseText(qwen))
        assertNull(app.models.licenseText(app.catalog.entry("gemma-3-4b-it")!!))
    }

    @Test
    fun aRuntimeWithAnOlderImporterCannotInstallANewerVersion() = runTest {
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { SourcesRuntime() }).start()
        app.models.runtime.first { it.importer == 1 }
        assertTrue(app.models.needsNewerRuntime(app.catalog.entry("gemma-3-4b-it")!!))
        assertFalse(app.models.needsNewerRuntime(app.catalog.entry("qwen3-0.6b")!!))
    }

    @Test
    fun aFailureSaysWhatHappenedAndWhatToDo() = runTest {
        val runtime = SourcesRuntime(InstallFailure(InstallErrors.NO_SPACE, "not enough space", bytesNeeded = 2_254_857_830, bytesFree = 943_718_400))
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        runtime.release.complete(Unit)
        app.models.download(qwen)
        val failed = app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Failed }["qwen3-0.6b"] as ModelStatus.Failed
        assertEquals(InstallErrors.NO_SPACE, failed.code)
        assertTrue(failed.message.contains("2.1 GB"), failed.message)
        assertEquals(InstallErrors.Action.Retry, failed.action)
        // not resumed by itself on the next start: the user frees space and retries
        app.settings.settings.first { it.pendingInstalls.isEmpty() }
    }

    @Test
    fun anotherAppsFailureIsInPlainWordsToo() = runTest {
        val runtime = SourcesRuntime()
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        app.models.connected.first { it }
        runtime.other.emit(RuntimeEvent.Pull("qwen3-0.6b", "download", 1, 100))
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Downloading }
        runtime.other.emit(RuntimeEvent.PullError("qwen3-0.6b", InstallErrors.ENGINE_TOO_OLD, "importer 1 < 2"))
        val failed = app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Failed }["qwen3-0.6b"] as ModelStatus.Failed
        assertEquals(InstallErrors.Action.UpdateApp, failed.action)
        assertEquals("This model needs a newer version of CavChat. Update CavChat to install it.", failed.message)
    }

    @Test
    fun anInstallGoesOnWhenTheAppStartsAgain() = runTest {
        // the app closes while it downloads: its scope ends, the install stays pending
        val first = SourcesRuntime()
        val session = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + kotlinx.coroutines.Job())
        val before = TestApp(session, catalogJson = SOURCES_CATALOG, runtime = { first }).start()
        before.models.download(before.catalog.entry("qwen3-0.6b")!!)
        before.models.status.first { it["qwen3-0.6b"] is ModelStatus.Downloading }
        session.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        assertEquals(listOf("qwen3-0.6b"), before.settings.settings.value.pendingInstalls)

        // the next start, on the same data: it goes on by itself
        val second = SourcesRuntime().also { it.release.complete(Unit) }
        val after = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { second }, platform = before.platform).start()
        assertEquals(listOf("qwen3-0.6b"), after.settings.settings.value.pendingInstalls)
        after.models.resumeInstalls()
        after.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        assertEquals(listOf("qwen3-0.6b"), second.pulls)
        after.settings.settings.first { it.pendingInstalls.isEmpty() }
    }

    @Test
    fun aCancelledInstallIsNotResumed() = runTest {
        val runtime = SourcesRuntime()
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.download(qwen)
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Downloading }
        app.models.cancel(qwen)
        app.models.status.first { it["qwen3-0.6b"] == ModelStatus.NotInstalled }
        app.settings.settings.first { it.pendingInstalls.isEmpty() }
    }

    @Test
    fun anUpdateDoneLeavesNoUpdateBadge() = runTest {
        // the runtime's catalog moved Qwen3 0.6B to version 2; version 1 is installed
        val v2 = SOURCES_CATALOG.replaceFirst("\"version\": 1, \"retired\": false", "\"version\": 2, \"retired\": false")
            .replaceFirst("\"installed\": false, \"update_available\": false", "\"installed\": true, \"installed_version\": 1, \"update_available\": true")
        val runtime = object : MeshClient by SourcesRuntime() {
            var installedNow = listOf(InstalledModel("qwen3-0.6b", "1", 600, false))
            val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
            override suspend fun hubCatalog() = v2
            override suspend fun installed() = installedNow
            override fun events(): Flow<RuntimeEvent> = other.onSubscription { emit(RuntimeEvent.Installed(installedNow)) }
        }
        val app = TestApp(backgroundScope, catalogJson = v2, runtime = { runtime }).start()
        app.catalog.refresh()
        assertEquals(setOf("qwen3-0.6b"), app.catalog.runtimeUpdates.value)
        app.models.updates.first { "qwen3-0.6b" in it }

        // updated (here, or by CavCode): the runtime reports the pull done and version 2 installed
        runtime.installedNow = listOf(InstalledModel("qwen3-0.6b", "2", 900, false))
        runtime.other.emit(RuntimeEvent.PullDone("qwen3-0.6b", "2"))
        runtime.other.emit(RuntimeEvent.Installed(runtime.installedNow))
        app.models.updates.first { it.isEmpty() }
        assertFalse(app.models.updateAvailable(app.catalog.entry("qwen3-0.6b")!!))
    }

    @Test
    fun anUpdateSaysWhatItDownloads() = runTest {
        // version 2 adds a projector: with the index, the runtime counts only what this device lacks
        val v2 = SOURCES_CATALOG.replaceFirst("\"version\": 1, \"retired\": false", "\"version\": 2, \"retired\": false")
            .replaceFirst("\"size_bytes\": 522640096,", "\"size_bytes\": 522640096, \"download_bytes\": 520000000,")
            .replaceFirst("\"installed\": false, \"update_available\": false", "\"installed\": true, \"installed_version\": 1, \"update_available\": true, \"update_bytes\": 641300000")
        val runtime = object : MeshClient by SourcesRuntime() {
            var catalogText = v2
            var installedNow = listOf(InstalledModel("qwen3-0.6b", "1", 600, false))
            val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
            override suspend fun hubCatalog() = catalogText
            override suspend fun installed() = installedNow
            override fun events(): Flow<RuntimeEvent> = other.onSubscription { emit(RuntimeEvent.Installed(installedNow)) }
        }
        val app = TestApp(backgroundScope, catalogJson = v2, runtime = { runtime }).start()
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        assertEquals(520_000_000L, qwen.downloadBytes)
        app.models.updates.first { "qwen3-0.6b" in it }
        assertEquals(641_300_000L, app.models.updateBytes(qwen))

        // a runtime that does not count it (before 0.9.2, or offline): the version's download
        runtime.catalogText = v2.replace(", \"update_bytes\": 641300000", "")
        app.catalog.refresh()
        assertEquals(setOf("qwen3-0.6b"), app.catalog.runtimeUpdates.value)
        assertEquals(520_000_000L, app.models.updateBytes(qwen))
        // and a catalog without download_bytes: the model's size
        assertEquals(522_640_096L, app.models.updateBytes(qwen.copy(downloadBytes = 0)))

        // updated: the count goes with the badge
        runtime.catalogText = v2
        app.catalog.refresh()
        assertEquals(641_300_000L, app.models.updateBytes(qwen))
        runtime.installedNow = listOf(InstalledModel("qwen3-0.6b", "2", 900, false))
        runtime.other.emit(RuntimeEvent.PullDone("qwen3-0.6b", "2"))
        runtime.other.emit(RuntimeEvent.Installed(runtime.installedNow))
        app.models.updates.first { it.isEmpty() }
        assertTrue(app.catalog.updateBytes.value.isEmpty())
    }

    @Test
    fun theStoresVersionIsNotTheCatalogs() = runTest {
        // the embedded runtime names what it installed by its store's version: `@v2` for the
        // catalog's version 1. Only the runtime's update_available says a v5 model has an update.
        val runtime = SourcesRuntime()
        runtime.installedNow = listOf(InstalledModel("qwen3-0.6b@v2", "m2", 600, false))
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        assertFalse(app.models.updateAvailable(app.catalog.entry("qwen3-0.6b")!!))
        assertTrue(app.models.updates.value.isEmpty())
    }

    @Test
    fun aRetiredModelOffersNoUpdate() = runTest {
        val runtime = SourcesRuntime()
        // installed at version 1; the catalog has version 2, but the model is retired
        runtime.installedNow = listOf(InstalledModel("llama3.2-1b", "1", 1000, false))
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        val s = app.models.status.first { it["llama3.2-1b"] is ModelStatus.Installed }["llama3.2-1b"]
        assertIs<ModelStatus.Installed>(s)
        assertFalse(app.models.updateAvailable(app.catalog.entry("llama3.2-1b")!!))
        assertFalse(app.catalog.entry("llama3.2-1b")!!.downloadable)
    }
}
