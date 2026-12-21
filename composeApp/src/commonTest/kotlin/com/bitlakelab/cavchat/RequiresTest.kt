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
 * Catalog v5 entries that name the runtime features their version needs (`requires`,
 * SOURCES.md §3): Phonon, kept by Ollama a tensor a blob, needs `ollama-tensors` (runtime 0.9.4);
 * Qwen3's version 2 needs a feature no runtime has yet, while version 1 is installed.
 */
private val REQUIRES_CATALOG = """
{
  "version": 5, "serial": 50, "importer_latest": 1,
  "models": [
    {
      "id": "phonon", "name": "Phonon", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 113000000, "version": 1, "importer_min": 1, "requires": ["ollama-tensors"],
      "sources": [{"kind": "ollama", "repository": "library/phonon", "tag": "latest",
                   "layers": {"files": [{"media_type": "application/vnd.ollama.image.json", "name": "config.json", "digest": "sha256:b5d0", "size": 4634}]}}],
      "convert": {"type": "keep"}, "installed": false, "update_available": false
    },
    {
      "id": "qwen3-0.6b", "name": "Qwen3 0.6B", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 522640096, "version": 2, "importer_min": 1, "requires": ["sources", "teleport"],
      "sources": [{"kind": "ollama", "repository": "library/qwen3", "tag": "0.6b", "layers": {"model": {"digest": "sha256:7f40", "size": 522640096}}}],
      "convert": {"type": "keep"}, "installed": true, "installed_version": 1, "update_available": true, "update_bytes": 1000
    },
    {
      "id": "smollm2-135m", "name": "SmolLM2 135M", "kind": "chat", "capabilities": {"text": true},
      "size_bytes": 138000000, "version": 1, "importer_min": 1,
      "sources": [{"kind": "hf", "repo": "o/r", "revision": "0123456789abcdef0123456789abcdef01234567",
                   "files": [{"path": "m.gguf", "role": "model", "sha256": "ab", "size": 138000000}]}],
      "convert": {"type": "keep"}, "installed": false, "update_available": false
    }
  ]
}
"""

/** A runtime that has [features], with Qwen3 0.6B installed at version 1; [refuseWith] fails every ensure as it starts. */
private class FeaturesRuntime(
    features: Set<String>,
    private val refuseWith: Throwable? = null,
) : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    val info = RuntimeInfo(features, importer = 1)
    val ensured = mutableListOf<Pair<String, EnsureOptions>>()
    var installedNow = listOf(InstalledModel("qwen3-0.6b", "1", 600, false))
    private val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)

    override suspend fun runtimeInfo() = info
    override suspend fun hubCatalog() = REQUIRES_CATALOG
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
    fun anEntrySaysTheFeaturesItsVersionNeeds() {
        val c = parseCatalog(REQUIRES_CATALOG)
        val phonon = c.models.first { it.id == "phonon" }
        assertEquals(listOf("ollama-tensors"), phonon.requires)
        assertEquals(listOf("ollama-tensors"), phonon.lacking(setOf("sources", "range-install")))
        assertTrue(phonon.needsNewerRuntime(1, setOf("sources", "range-install")))
        assertFalse(phonon.needsNewerRuntime(1, setOf("sources", "range-install", "ollama-tensors")))
        // features not known yet: the runtime decides
        assertFalse(phonon.needsNewerRuntime(null, emptySet()))
        val smol = c.models.first { it.id == "smollm2-135m" }
        assertEquals(emptyList(), smol.requires)
        assertFalse(smol.needsNewerRuntime(1, setOf("sources")))
    }

    @Test
    fun aVersionTheRuntimeLacksAFeatureForIsNeverAskedOfIt() = runTest {
        // a runtime before 0.9.4 ignores `requires` and fails on the source: it is never asked
        val runtime = FeaturesRuntime(setOf("sources", "range-install"))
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
        val runtime = FeaturesRuntime(setOf("sources", "range-install", "ollama-tensors"))
        val app = TestApp(backgroundScope, catalogJson = REQUIRES_CATALOG, runtime = { runtime }).start()
        app.models.runtime.first { it.sources }
        app.catalog.refresh()
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is ModelStatus.Installed }
        // the runtime says version 2 is out; this runtime cannot install it, so no update is offered
        assertEquals(setOf("qwen3-0.6b"), app.catalog.runtimeUpdates.value)
        assertEquals(emptySet(), app.models.updates.value)
        assertFalse(app.models.needsNewerRuntime(app.catalog.entry("phonon")!!))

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
        val runtime = FeaturesRuntime(setOf("sources", "range-install", "ollama-tensors", "teleport"))
        val app = TestApp(backgroundScope, catalogJson = REQUIRES_CATALOG, runtime = { runtime }).start()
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
        // runtime 0.9.4 checks `requires` itself; one whose features the app does not know yet
        val refusal = CavsMeshException("MESH-E-ENGINE-TOO-OLD", "smollm2-135m version 1 needs the runtime feature teleport")
        val runtime = FeaturesRuntime(setOf("sources"), refuseWith = refusal)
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
