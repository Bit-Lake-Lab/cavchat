package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.models.Leftovers
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A runtime that lists what [installedNow] holds and removes from it: every model whose name the
 * catalog does not have is a leftover.
 */
private class Holding(var installedNow: List<InstalledModel>, private val names: Map<String, String> = emptyMap()) :
    MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    val removed = mutableListOf<String>()
    val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)

    override suspend fun installed() = installedNow
    override fun installedName(model: String) = names[model]
    override fun events(): Flow<RuntimeEvent> = other.onSubscription { emit(RuntimeEvent.Installed(installedNow)) }
    override suspend fun remove(model: String): Long {
        removed += model
        val gone = installedNow.filter { it.model == model }
        installedNow = installedNow - gone.toSet()
        return gone.sumOf { it.bytesOnDisk }
    }
}

class LeftoversTest {
    private val v5 = parseCatalog(SOURCES_CATALOG)

    @Test
    fun whatNoEntryNamesIsLeftOver() {
        val installed = listOf(
            // the phone's store: v4's Pocket TTS under its old name, at the store's version
            InstalledModel("pocket-tts-en@v2", "m1", 170_000_000, false),
            // a v5 model, by its store name and by its id
            InstalledModel("qwen3-0.6b@v2", "m2", 600, false),
            InstalledModel("gemma-3-4b-it", "1", 900, false),
            // a v4 install that keeps its name in v5 (Kokoro's entry has a reference)
            InstalledModel("kokoro@v1", "m3", 300, false),
            // a file, not a model
            InstalledModel("files:cavchat/catalog.json", "f", 10, false),
        )
        val left = Leftovers.of(v5, installed)
        assertEquals(listOf("pocket-tts-en"), left.map { it.id })
        val e = left.single()
        assertEquals("pocket-tts-en@v2", e.model)
        assertEquals("pocket-tts-en", e.displayName)
        assertEquals(170_000_000, e.sizeBytes)
        assertTrue(e.retired && e.leftover)
        assertFalse(e.downloadable)
    }

    @Test
    fun theRuntimesNameIsShownWhenItGivesOne() {
        val left = Leftovers.of(v5, listOf(InstalledModel("qwen4-35b-a3b", "v1", 35_000_000_000, false))) { m -> if (m == "qwen4-35b-a3b") "Qwen4 35B A3B" else null }
        assertEquals("Qwen4 35B A3B", left.single().displayName)
    }

    @Test
    fun nothingIsLeftOverBeforeTheRuntimesCatalogIsRead() {
        val installed = listOf(InstalledModel("pocket-tts-en@v2", "m1", 170, false))
        // no catalog yet
        assertTrue(Leftovers.of(parseCatalog("""{"version":5,"models":[]}"""), installed).isEmpty())
        // the hub's catalog: its installs keep their entries
        assertTrue(Leftovers.of(parseCatalog(UNIFIED_CATALOG), listOf(InstalledModel("not-in-the-hub@v1", "m", 1, false))).isEmpty())
    }

    @Test
    fun aLeftoverShowsAsInstalledAndCanBeRemoved() = runTest {
        val runtime = Holding(
            listOf(InstalledModel("qwen3-0.6b", "1", 600, false), InstalledModel("qwen4-35b-a3b", "v1", 35_000, false)),
            names = mapOf("qwen4-35b-a3b" to "Qwen4 35B A3B"),
        )
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        app.models.status.first { it["qwen4-35b-a3b"] is ModelStatus.Installed }
        val e = app.catalog.entry("qwen4-35b-a3b")!!
        assertTrue(e.leftover && e.retired)
        assertEquals("Qwen4 35B A3B", e.displayName)
        // the catalog's own models keep their entries, and a leftover offers no update
        assertFalse(app.catalog.entry("qwen3-0.6b")!!.leftover)
        assertFalse(app.models.updateAvailable(e))

        assertEquals(35_000, app.models.delete(e))
        assertEquals(listOf("qwen4-35b-a3b"), runtime.removed)
        assertNull(app.catalog.entry("qwen4-35b-a3b"))
        assertNull(app.models.status.value["qwen4-35b-a3b"])
        assertTrue(app.models.status.value["qwen3-0.6b"] is ModelStatus.Installed)
    }

    @Test
    fun aRetiredEntryIsNoLeftover() = runTest {
        val runtime = Holding(listOf(InstalledModel("llama3.2-1b", "1", 1000, false)))
        val app = TestApp(backgroundScope, catalogJson = SOURCES_CATALOG, runtime = { runtime }).start()
        app.models.status.first { it["llama3.2-1b"] is ModelStatus.Installed }
        // retired in the catalog, but its own entry: not a leftover
        assertFalse(app.catalog.entry("llama3.2-1b")!!.leftover)
        assertTrue(app.catalog.catalog.value.models.none { it.leftover })
    }
}
