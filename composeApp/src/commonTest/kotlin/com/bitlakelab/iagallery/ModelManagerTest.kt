package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.catalog.DeviceFit
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ModelManagerTest {
    @Test
    fun downloadDeleteAndStatus() = runTest {
        val app = TestApp(backgroundScope).start()
        val chat = app.catalog.entry("chat")!!
        assertEquals(ModelStatus.NotInstalled, app.models.statusOf("chat"))
        app.models.download(chat)
        val installed = app.models.status.first { it["chat"] is ModelStatus.Installed }["chat"] as ModelStatus.Installed
        assertTrue(installed.loaded)
        assertTrue(installed.bytesOnDisk > 0)
        app.models.delete(chat)
        assertEquals(ModelStatus.NotInstalled, app.models.statusOf("chat"))
    }

    @Test
    fun cancelGoesBackToNotInstalled() = runTest {
        val app = TestApp(backgroundScope).start()
        val chat = app.catalog.entry("chat")!!
        app.models.download(chat)
        app.models.status.first { it["chat"] is ModelStatus.Downloading }
        app.models.cancel(chat)
        app.models.status.first { it["chat"] == ModelStatus.NotInstalled }
    }

    @Test
    fun licenceAndFit() = runTest {
        val app = TestApp(backgroundScope).start()
        val chat = app.catalog.entry("chat")!!
        assertTrue(app.models.needsLicense(chat))
        app.models.acceptLicense(chat)
        assertFalse(app.models.needsLicense(chat))
        assertIs<DeviceFit.Result.TooLittleRam>(app.models.fit(app.catalog.entry("big")!!))
        assertEquals(DeviceFit.Result.Fits, app.models.fit(chat))
    }

    @Test
    fun hostPicksAModelAndMakesItReady() = runTest {
        val app = TestApp(backgroundScope).start()
        val host = ModelHost(listOf("llm_chat"), null, app.models, app.catalog, app.settings, backgroundScope)
        // the first downloadable model for the task, then the download makes it ready
        assertEquals("chat", host.selected.first { it != null }!!.id)
        host.readiness.first { it is ModelHost.Readiness.NeedsDownload }
        app.models.download(app.catalog.entry("chat")!!)
        val ready = host.readiness.first { it is ModelHost.Readiness.Ready } as ModelHost.Readiness.Ready
        assertEquals("demo", ready.engine)
        // an installed model is preferred when a feature opens without a choice
        val other = ModelHost(listOf("llm_chat", "llm_ask_image"), null, app.models, app.catalog, app.settings, backgroundScope)
        assertEquals("chat", other.selected.first { it != null }!!.id)
        other.select("vision")
        assertEquals("vision", other.selected.first { it?.id == "vision" }!!.id)
        other.readiness.first { it is ModelHost.Readiness.NeedsDownload }
    }

    @Test
    fun modelsNotInTheRepositoryAreNotDownloadable() = runTest {
        val app = TestApp(backgroundScope).start()
        assertFalse(app.catalog.entry("later")!!.downloadable)
        assertEquals(4, app.catalog.forTask("llm_chat").size)
    }
}
