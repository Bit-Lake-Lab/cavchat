package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.engine.InstallErrors
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.RuntimeInfo
import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Catalog v5 as a runtime passes it on, with what it lacks of each version's `requires`
 * (`missing_features`, cavs-mesh 0.9.5): Phonon and Qwen3's version 2 need a feature this runtime
 * does not have (`teleport`), while Qwen3's version 1 is installed.
 */
private val REQUIRES_CATALOG = """
{
  "version": 5, "serial": 50, "importer_latest": 1, "importer": 1,
  "features": ["sources", "range-install", "ollama-tensors", "ollama-quant"],
  "models": [
    {
      "id": "phonon", "name": "Phonon", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 113000000, "version": 1, "importer_min": 1, "requires": ["ollama-tensors", "teleport"], "missing_features": ["teleport"],
      "sources": [{"kind": "ollama", "repository": "library/phonon", "tag": "latest",
                   "layers": {"files": [{"media_type": "application/vnd.ollama.image.json", "name": "config.json", "digest": "sha256:b5d0", "size": 4634}]}}],
      "convert": {"type": "keep"}, "installed": false, "update_available": false
    },
    {
      "id": "qwen3-0.6b", "name": "Qwen3 0.6B", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 522640096, "version": 2, "importer_min": 1, "requires": ["sources", "teleport"], "missing_features": ["teleport"],
      "sources": [{"kind": "ollama", "repository": "library/qwen3", "tag": "0.6b", "layers": {"model": {"digest": "sha256:7f40", "size": 522640096}}}],
      "convert": {"type": "keep"}, "installed": true, "installed_version": 1, "update_available": true, "update_bytes": 1000
    },
    {
      "id": "smollm2-135m", "name": "SmolLM2 135M", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 138000000, "version": 1, "importer_min": 1, "missing_features": [],
      "sources": [{"kind": "hf", "repo": "o/r", "revision": "0123456789abcdef0123456789abcdef01234567",
                   "files": [{"path": "m.gguf", "role": "model", "sha256": "ab", "size": 138000000}]}],
      "convert": {"type": "keep"}, "installed": false, "update_available": false
    }
  ]
}
"""

/**
 * A runtime that passes on [catalog], with Qwen3 0.6B installed at version 1; [refuseWith] fails
 * every ensure as it starts.
 */
private class FeaturesRuntime(
    private val catalog: String = REQUIRES_CATALOG,
    private val refuseWith: Throwable? = null,
    features: Set<String> = setOf("sources", "range-install", "ollama-tensors", "ollama-quant"),
) : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    val info = RuntimeInfo(features, importer = 1)
    val ensured = mutableListOf<Pair<String, EnsureOptions>>()
    var installedNow = listOf(InstalledModel("qwen3-0.6b", "1", 600, false))
    private val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)

    override suspend fun runtimeInfo() = info
    override suspend fun hubCatalog() = catalog
    override suspend fun installed() = installedNow
    override fun events(): Flow<RuntimeEvent> = other.onSubscription {
        emit(RuntimeEvent.Installed(installedNow))
        emit(RuntimeEvent.Status(emptyList(), null))
    }

    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow {
        ensured += model to options
        emit(EnsureEvent.Progress("resolve", 0, 0))
        refuseWith?.let { throw it }
        emit(EnsureEvent.Progress("load", 0, 1))
        emit(EnsureEvent.Ready(model, "1", 100, false, "fake"))
    }
}

class RequiresTest {
    @Test
    fun theRuntimeSaysWhatItLacksForAVersion() {
        val c = parseCatalog(REQUIRES_CATALOG)
        val phonon = c.models.first { it.id == "phonon" }
        assertEquals(listOf("teleport"), phonon.missingFeatures)
        assertTrue(phonon.needsNewerRuntime(1))
        val smol = c.models.first { it.id == "smollm2-135m" }
        assertEquals(emptyList(), smol.missingFeatures)
        assertFalse(smol.needsNewerRuntime(1))
        // the importer still counts
        assertTrue(smol.copy(importerMin = 2).needsNewerRuntime(1))
        // the phones' runtime names its features and importer in the catalog it passes on
        assertEquals(setOf("sources", "range-install", "ollama-tensors", "ollama-quant"), com.bitlakelab.cavchat.engine.featuresIn(REQUIRES_CATALOG))
        assertEquals(1, com.bitlakelab.cavchat.engine.importerIn(REQUIRES_CATALOG))
        assertEquals(emptySet(), com.bitlakelab.cavchat.engine.featuresIn("""{"version": 5, "models": []}"""))
        assertEquals(
            "model runtime features [ollama-quant, ollama-tensors, range-install, sources], importer 1; catalog serial 50: " +
                "3 models, 3 marked with missing_features, 2 lacking a feature",
            com.bitlakelab.cavchat.engine.runtimeSummary(REQUIRES_CATALOG),
        )
    }

    @Test
    fun aVersionTheRuntimeLacksAFeatureForIsNeverAskedOfIt() = runTest {
        val runtime = FeaturesRuntime()
        val app = TestApp(backgroundScope, catalogJson = REQUIRES_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        val phonon = app.catalog.entry("phonon")!!
        assertTrue(app.models.needsNewerRuntime(phonon))

        app.models.download(phonon)
        val failed = app.models.status.first { it["phonon"] is ModelStatus.Failed }["phonon"] as ModelStatus.Failed
        assertEquals(InstallErrors.ENGINE_TOO_OLD, failed.code)
        assertEquals(InstallErrors.Action.UpdateApp, failed.action)
        assertEquals("This model needs a newer version of CavChat. Update CavChat to install it.", failed.message)
        assertEquals(emptyList(), runtime.ensured.map { it.first })
        // not taken up again on the next start, and nothing about the GPU
        app.settings.settings.first { it.pendingInstalls.isEmpty() }
        assertEquals(emptyMap(), app.models.gpuFailed.value)

        // the chat readying it: the same words, without the runtime
        val e = assertFailsWith<InstallFailure> { app.models.prepare(phonon).toList() }
        assertEquals("This model needs a newer version of CavChat. Update CavChat to install it.", ModelManager.describe(e))
        assertEquals(emptyList(), runtime.ensured.map { it.first })

        // a model with no `requires` installs as before
        app.models.download(app.catalog.entry("smollm2-135m")!!)
        app.models.status.first { it["smollm2-135m"] is ModelStatus.Installed }
        assertEquals(listOf("smollm2-135m"), runtime.ensured.map { it.first })
    }

    @Test
    fun anInstalledModelStaysAtItsVersionWhenTheNextNeedsANewerRuntime() = runTest {
        val runtime = FeaturesRuntime()
        val app = TestApp(backgroundScope, catalogJson = REQUIRES_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        // the runtime says version 2 is out; this runtime cannot install it, so no update is offered
        assertEquals(setOf("qwen3-0.6b"), app.catalog.runtimeUpdates.value)
        assertEquals(emptySet(), app.models.updates.value)

        // asked anyway (an update started before): the model loads at the version it has
        app.models.update(qwen)
        app.models.status.first { s -> runtime.ensured.isNotEmpty() && s["qwen3-0.6b"] is ModelStatus.Installed }
        val (model, options) = runtime.ensured.single()
        assertEquals("qwen3-0.6b", model)
        assertFalse(options.update)
        assertFalse(EnsureArgs.UPDATE in options.engineArgs)
    }

    @Test
    fun aRuntimeWithTheFeatureIsOfferedTheVersion() = runTest {
        // a runtime that has `teleport`: it lacks nothing
        val lacksNothing = REQUIRES_CATALOG.replace("\"missing_features\": [\"teleport\"]", "\"missing_features\": []")
        val runtime = FeaturesRuntime(lacksNothing, features = setOf("sources", "range-install", "ollama-tensors", "ollama-quant", "teleport"))
        val app = TestApp(backgroundScope, catalogJson = lacksNothing, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        app.models.updates.first { "qwen3-0.6b" in it }
        val phonon = app.catalog.entry("phonon")!!
        assertFalse(app.models.needsNewerRuntime(phonon))
        app.models.download(phonon)
        app.models.status.first { it["phonon"] is ModelStatus.Installed }
        assertEquals(listOf("phonon"), runtime.ensured.map { it.first })
    }

    @Test
    fun aRuntimeThatRefusesTheVersionSaysToUpdateCavChatAndBlamesNoGpu() = runTest {
        // the runtime refuses a version itself (a catalog it has not marked yet)
        val refusal = CavsMeshException("MESH-E-ENGINE-TOO-OLD", "smollm2-135m version 1 needs the runtime feature teleport")
        val runtime = FeaturesRuntime(refuseWith = refusal)
        val app = TestApp(backgroundScope, catalogJson = REQUIRES_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.models.download(app.catalog.entry("smollm2-135m")!!)
        val failed = app.models.status.first { it["smollm2-135m"] is ModelStatus.Failed }["smollm2-135m"] as ModelStatus.Failed
        assertEquals(InstallErrors.Action.UpdateApp, failed.action)
        assertEquals("This model needs a newer version of CavChat. Update CavChat to install it.", failed.message)
        assertEquals(1, runtime.ensured.size, "not tried again on the CPU")
        assertEquals(emptyMap(), app.models.gpuFailed.value)
        assertFalse(ModelManager.isGpuFailure(refusal))
        assertEquals("This model needs a newer version of CavChat. Update CavChat to install it.", ModelManager.describe(refusal))
    }
}
