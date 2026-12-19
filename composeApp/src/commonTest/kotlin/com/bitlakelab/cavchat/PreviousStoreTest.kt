package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.models.PreviousStore
import com.bitlakelab.cavchat.platform.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviousStoreTest {
    private val pins = """{
        "gemma-4-e4b-it": {"name": "gemma-4-e4b-it", "version": 2, "manifest_id": "52c8", "format": "gguf"},
        "kokoro": {"name": "kokoro", "version": 1, "manifest_id": "aa", "format": "gguf"},
        "whisper-small": {"name": "whisper-small", "version": 1, "manifest_id": "bb", "format": "gguf"},
        "functiongemma-270m-it": {"name": "functiongemma-270m-it", "version": 1, "manifest_id": "cc", "format": "gguf"}
    }"""

    private class Setup(val app: TestApp, val store: PreviousStore, val dir: String, val runtime: FakeMeshClient)

    private suspend fun setup(scope: kotlinx.coroutines.CoroutineScope, stepDelayMs: Long = 1, inUse: () -> Boolean = { false }): Setup {
        lateinit var runtime: FakeMeshClient
        val app = TestApp(scope, catalogJson = UNIFIED_CATALOG, runtime = {
            FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = stepDelayMs).also { runtime = it }
        })
        val dir = Files.join(app.platform.dataDir, "mesh")
        Files.writeText(Files.join(dir, "pins.json"), pins)
        Files.writeBytes(Files.join(dir, "cache/tensors/00/abc"), ByteArray(10_000))
        app.start()
        val store = PreviousStore(dir, app.catalog, app.models, scope, Files.join(app.platform.dataDir, "previous-store.json"), inUse)
        app.engines.client.installed()
        return Setup(app, store, dir, runtime)
    }

    @Test
    fun theOldModelsMoveThenTheOldFolderCanBeFreed() = runTest {
        val s = setup(backgroundScope)
        // one of them is in the shared runtime already (CavCode downloaded it)
        s.app.models.download(s.app.catalog.entry("whisper-small")!!)
        s.app.models.status.first { it["whisper-small"] is ModelStatus.Installed }

        s.store.scan()
        val before = s.store.state.first { it.present && it.movable.isNotEmpty() }
        assertEquals(listOf("gemma-4-e4b-it", "kokoro", "whisper-small"), before.movable)
        assertEquals(listOf("functiongemma-270m-it"), before.notInCatalog)
        assertTrue(before.bytes >= 10_000)
        assertEquals(listOf("gemma-4-e4b-it", "kokoro"), before.waiting)
        assertFalse(before.canFree)

        s.store.migrate()
        val after = s.store.state.first { it.waiting.isEmpty() }
        assertTrue(after.canFree)
        assertTrue(s.app.models.isInstalled("gemma-4-e4b-it") && s.app.models.isInstalled("kokoro"))
        // the old folder stays until asked
        assertTrue(Files.exists(Files.join(s.dir, "pins.json")))

        val freed = s.store.free()
        assertTrue(freed >= 10_000)
        assertFalse(Files.exists(s.dir))
        assertFalse(s.store.state.first { !it.present }.canFree)
        assertEquals(0, s.store.free())
    }

    @Test
    fun aCancelledMoveIsNotTriedAgain() = runTest {
        val s = setup(backgroundScope, stepDelayMs = 200)
        s.store.migrate()
        s.app.models.status.first { it["gemma-4-e4b-it"] is ModelStatus.Downloading }
        s.app.models.cancel(s.app.catalog.entry("gemma-4-e4b-it")!!)
        s.store.state.first { it.waiting == emptyList<String>() && s.app.models.isInstalled("kokoro") && s.app.models.isInstalled("whisper-small") }
        assertFalse(s.app.models.isInstalled("gemma-4-e4b-it"))
        assertTrue(s.store.state.value.canFree)

        // the next start: what was declined stays declined, what moved is not moved again
        val again = PreviousStore(s.dir, s.app.catalog, s.app.models, backgroundScope, Files.join(s.app.platform.dataDir, "previous-store.json"))
        again.migrate()
        assertEquals(ModelStatus.NotInstalled, s.app.models.statusOf("gemma-4-e4b-it"))
        assertTrue(again.state.first { it.present && it.movable.isNotEmpty() }.canFree)
    }

    @Test
    fun aStoreAPreviousVersionHasOpenIsNotFreed() = runTest {
        val s = setup(backgroundScope, inUse = { true })
        s.store.migrate()
        val st = s.store.state.first { it.present && it.waiting.isEmpty() && it.movable.isNotEmpty() }
        assertTrue(st.inUse)
        assertFalse(st.canFree)
        assertEquals(0, s.store.free())
        assertTrue(Files.exists(s.dir))
    }

    @Test
    fun noOldStoreNothingToDo() = runTest {
        val app = TestApp(backgroundScope, catalogJson = UNIFIED_CATALOG, runtime = { FakeMeshClient(null, 1, 1) }).start()
        val store = PreviousStore(Files.join(app.platform.dataDir, "mesh"), app.catalog, app.models, backgroundScope, Files.join(app.platform.dataDir, "previous-store.json"))
        store.migrate()
        assertFalse(store.state.value.present)
        assertFalse(store.state.value.canFree)
        assertTrue(app.models.status.value.values.none { it is ModelStatus.Downloading })
    }

    @Test
    fun oldNamesFindTheirEntries() {
        val c = com.bitlakelab.cavchat.catalog.parseCatalog(
            """{"version":4,"models":[{"id":"pocket-tts-100m","ref":"pocket-tts-en@v1","kind":"text_to_speech"},{"id":"gemma-4-e2b-it","ref":"gemma-4-e2b-it@v1"}]}""",
        )
        val (found, lost) = PreviousStore.match(listOf("pocket-tts-en", "gemma-4-e2b-it", "functiongemma-270m-it"), c.models)
        assertEquals(listOf("pocket-tts-100m", "gemma-4-e2b-it"), found.map { it.id })
        assertEquals(listOf("functiongemma-270m-it"), lost)
    }
}
