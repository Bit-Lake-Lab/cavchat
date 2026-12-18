package com.bitlakelab.iagallery

import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.iagallery.engine.DemoMeshClient
import com.bitlakelab.iagallery.engine.MeshClient
import com.bitlakelab.iagallery.feature.chat.ChatFeatures
import com.bitlakelab.iagallery.feature.chat.ConversationStore
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.ui.chat.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A runtime that keeps the names it was asked to fetch. */
private class Fetching(private val demo: DemoMeshClient = DemoMeshClient(null, 1, 1)) : MeshClient by demo {
    override val kind = "mesh"
    val ensured = mutableListOf<String>()
    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> {
        ensured += model
        return demo.ensure(model, options)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LaunchCatalogTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aLaunchDownloadUsesTheLaunchCatalog() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val runtime = Fetching()
        val app = TestApp(backgroundScope, runtime = { runtime })
        val path = Files.join(app.platform.dataDir, "launch-catalog.json")
        Files.writeText(path, TestApp.DEFAULT_CATALOG.replace("\"chat@latest\"", "\"chat@v1\""))
        val options = LaunchOptions.fromValues(
            mapOf("route" to "task:llm_chat:chat", "prompt" to "Hi", "download" to "1", "accept-license" to "1", "catalog" to path),
        )
        app.start()
        val launch = LaunchRequests(options)
        // the launch catalog is still loading: the screen waits instead of fetching the bundled catalog's model
        launch.catalogLoading(true)
        val vm = ChatViewModel(
            ChatFeatures.aiChat, "chat", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform), launch,
        )
        assertEquals(emptyList(), runtime.ensured)
        app.settings.update { it.copy(catalogUrl = path) }
        app.catalog.refresh()
        launch.catalogLoading(false)
        vm.conversation.first { c -> c.messages.any { it.role == com.bitlakelab.iagallery.feature.chat.MessageRole.Assistant } }
        vm.busy.first { !it }
        assertEquals(listOf("chat@v1"), runtime.ensured.distinct())
    }

    @Test
    fun aCatalogThatRenamesTheModelReloadsIt() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val runtime = Fetching()
        val app = TestApp(backgroundScope, runtime = { runtime }).start()
        val entry = app.catalog.entry("chat")!!
        app.models.acceptLicense(entry)
        app.models.download(entry)
        val vm = ChatViewModel(ChatFeatures.aiChat, "chat", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform))
        vm.host.readiness.first { it is com.bitlakelab.iagallery.models.ModelHost.Readiness.Ready }
        val path = Files.join(app.platform.dataDir, "next-catalog.json")
        Files.writeText(path, TestApp.DEFAULT_CATALOG.replace("\"chat@latest\"", "\"chat@v2\""))
        app.settings.update { it.copy(catalogUrl = path) }
        app.catalog.refresh()
        vm.host.readiness.first { it is com.bitlakelab.iagallery.models.ModelHost.Readiness.Ready && "chat@v2" in runtime.ensured }
        assertEquals("chat@v2", runtime.ensured.last())
    }
}
