package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A runtime with Gemma 4 E4B v1 installed, while the catalog has moved to v2. */
private class OneVersionBehind : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    var version = "v1"
    val asked = mutableListOf<EnsureOptions>()
    override suspend fun installed() = listOf(InstalledModel("gemma-4-e4b-it", version, 4_300_000_000, false))
    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> {
        asked += options
        if (EnsureArgs.UPDATE in options.engineArgs) version = "v2"
        return flowOf(EnsureEvent.Ready(model, version, 0, false, "fake"))
    }
}

class ModelUpdatesTest {
    @Test
    fun anInstalledModelBehindTheCatalogHasAnUpdate() = runTest {
        val runtime = OneVersionBehind()
        val app = TestApp(backgroundScope, catalogJson = UNIFIED_CATALOG, runtime = { runtime }).start()
        val gemma = app.catalog.entry("gemma-4-e4b-it")!!
        val installed = app.models.status.first { it["gemma-4-e4b-it"] is ModelStatus.Installed }["gemma-4-e4b-it"] as ModelStatus.Installed
        assertEquals("v1", installed.version)
        app.models.updates.first { "gemma-4-e4b-it" in it }
        assertTrue(app.models.updateAvailable(gemma))
        assertFalse(app.models.updateAvailable(app.catalog.entry("qwen3.5-0.8b")!!))

        app.models.update(gemma)
        app.models.updates.first { it.isEmpty() }
        assertTrue(EnsureArgs.UPDATE in runtime.asked.last().engineArgs)
        assertEquals("v2", (app.models.statusOf("gemma-4-e4b-it") as ModelStatus.Installed).version)
    }
}
