package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A runtime another app uses too: what that app does arrives as events. */
private class SharedRuntime : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    var installedNow = listOf<InstalledModel>()
    val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
    override val kind = "shared"
    override suspend fun installed() = installedNow
    override fun events(): Flow<RuntimeEvent> = other.onSubscription {
        emit(RuntimeEvent.Installed(installedNow))
        emit(RuntimeEvent.Status(emptyList(), null))
    }

    /** The other app installed or removed something. */
    suspend fun change(vararg models: String) {
        installedNow = models.map { InstalledModel(it, "m-$it", 1000, false) }
        other.emit(RuntimeEvent.Installed(installedNow))
    }
}

class RuntimeEventsTest {
    @Test
    fun whatAnotherAppDoesShowsHere() = runTest {
        val runtime = SharedRuntime()
        val app = TestApp(backgroundScope, runtime = { runtime }).start()
        app.models.connected.first { it }

        // its download, with progress, then installed
        runtime.other.emit(RuntimeEvent.Pull("chat@latest", "fetch", 10, 100))
        val s = app.models.status.first { it["chat"] is ModelStatus.Downloading }["chat"] as ModelStatus.Downloading
        assertEquals(0.1f, s.fraction)
        runtime.other.emit(RuntimeEvent.PullDone("chat@latest", "v1"))
        runtime.change("chat@latest")
        app.models.status.first { it["chat"] is ModelStatus.Installed }

        // loaded by the other app
        runtime.other.emit(RuntimeEvent.Status(listOf("chat@latest"), null))
        app.models.resident.first { "chat" in it }
        assertTrue((app.models.statusOf("chat") as ModelStatus.Installed).loaded)

        // removed by the other app
        runtime.change()
        app.models.status.first { it["chat"] == ModelStatus.NotInstalled }

        // a download the other app cancels
        runtime.other.emit(RuntimeEvent.Pull("vision@latest", "fetch", 1, 100))
        app.models.status.first { it["vision"] is ModelStatus.Downloading }
        runtime.other.emit(RuntimeEvent.PullError("vision@latest", "cancelled", "cancelled"))
        app.models.status.first { it["vision"] == ModelStatus.NotInstalled }

        // and one that fails
        runtime.other.emit(RuntimeEvent.Pull("vision@latest", "fetch", 1, 100))
        app.models.status.first { it["vision"] is ModelStatus.Downloading }
        runtime.other.emit(RuntimeEvent.PullError("vision@latest", "source_unreachable", "the hub does not answer"))
        val failed = app.models.status.first { it["vision"] is ModelStatus.Failed }["vision"]
        // in plain words, with the runtime's code kept
        assertEquals("source_unreachable", (failed as ModelStatus.Failed).code)
        assertTrue(failed.message.startsWith("Could not reach"), failed.message)
    }

    @Test
    fun aReconnectionSnapshotReplacesWhatWasKnown() = runTest {
        val runtime = SharedRuntime()
        val app = TestApp(backgroundScope, runtime = { runtime }).start()
        app.models.connected.first { it }
        runtime.other.emit(RuntimeEvent.Pull("chat@latest", "fetch", 10, 100))
        app.models.status.first { it["chat"] is ModelStatus.Downloading }
        // the link dropped while the download ended elsewhere; the snapshot says it is installed
        runtime.other.emit(RuntimeEvent.Connection(false))
        app.models.connected.first { !it }
        runtime.other.emit(RuntimeEvent.Connection(true))
        runtime.change("chat@latest")
        app.models.status.first { it["chat"] is ModelStatus.Installed }
    }

    @Test
    fun theDemoEngineReportsItsOwnDownloads() = runTest {
        val demo = FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1)
        val events = backgroundScope.async { demo.events().take(2 + 16 + 4 + 1).toList() }
        testScheduler.runCurrent()
        demo.ensure("m").collect {}
        val got = events.await()
        assertIs<RuntimeEvent.Installed>(got[0])
        assertIs<RuntimeEvent.Status>(got[1])
        assertTrue(got.filterIsInstance<RuntimeEvent.Pull>().any { it.phase == "fetch" && it.done == it.total })
        assertTrue(got.none { it is RuntimeEvent.Pull && it.phase == "load" })
        assertEquals("m", (got.first { it is RuntimeEvent.PullDone } as RuntimeEvent.PullDone).model)
        assertEquals(listOf("m"), (got.last() as RuntimeEvent.Installed).models.map { it.model })
    }
}
