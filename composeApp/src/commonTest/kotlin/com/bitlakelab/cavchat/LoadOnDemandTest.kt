package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.models.ModelHost.Readiness
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Os
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavs.mesh.Device
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A model loads when it is used, not when the app opens; a load can be stopped; with several
 * models the user says which (the embedded runtime's rules, as on phones).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoadOnDemandTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** The embedded runtime's way of loading: once begun it ends, whoever stopped waiting for it. */
    private class Runtime(private val fake: FakeMeshClient, private val loadMs: Long) : MeshClient by fake {
        val loads = mutableListOf<String>()
        val unloads = mutableListOf<String>()
        val inMemory = mutableSetOf<String>()
        var most = 0
        override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = channelFlow {
            send(EnsureEvent.Progress("resolve", 1, 1))
            if (model !in inMemory) {
                send(EnsureEvent.Progress("load", 0, 1))
                withContext(NonCancellable) {
                    loads += model
                    inMemory += model
                    most = maxOf(most, inMemory.size)
                    delay(loadMs)
                    fake.ensure(model, options).collect {}
                }
            }
            send(EnsureEvent.Ready(model, "m", 0, true, "native", "cpu", loadMs))
        }.buffer(Channel.UNLIMITED)

        override suspend fun unload(model: String) { unloads += model; inMemory -= model; fake.unload(model) }
    }

    private class Started(val app: TestApp, val vm: ChatViewModel, val runtime: Runtime)

    /** The app opened again with [installed] on the device. */
    private suspend fun TestScope.reopened(installed: List<String>, lastModel: String = "", defaultModel: String = ""): Started {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val platform = TestPlatform()
        val state = Files.join(platform.dataDir, "fake-installed.json")
        Files.writeText(state, installed.joinToString(",", "[", "]") { "\"$it@latest\"" })
        val runtime = Runtime(FakeMeshClient(state), loadMs = 10_000)
        val app = TestApp(backgroundScope, runtime = { runtime }, platform = platform)
        app.settings.update { it.copy(lastModel = lastModel, defaultModel = defaultModel) }
        app.start()
        val vm = ChatViewModel(ChatFeatures.aiChat, null, app.engines, app.models, app.catalog, app.settings, ConversationStore(platform))
        vm.host.readiness.first { it is Readiness.Idle }
        return Started(app, vm, runtime)
    }

    @Test
    fun openingTheAppLoadsNothing() = runTest {
        val s = reopened(listOf("chat"), lastModel = "chat")
        advanceTimeBy(60_000)
        assertEquals(Readiness.Idle, s.vm.host.readiness.value)
        assertEquals(emptyList(), s.runtime.loads)
    }

    @Test
    fun writingLoadsTheOnlyModelAndTheMessageWaitsForIt() = runTest {
        val s = reopened(listOf("chat"), lastModel = "chat")
        s.vm.writing()
        assertIs<Readiness.Preparing>(s.vm.host.readiness.value)
        s.vm.send("Hello")
        assertNull(s.vm.choosing.value)
        s.vm.busy.first { !it }
        assertEquals(listOf(MessageRole.User, MessageRole.Assistant), s.vm.conversation.value.messages.map { it.role })
        assertEquals(listOf("chat@latest"), s.runtime.loads)
    }

    @Test
    fun aStoppedLoadStaysStoppedAndLeavesTheMemory() = runTest {
        val s = reopened(listOf("chat"), lastModel = "chat")
        s.vm.writing()
        advanceTimeBy(1_000)
        s.vm.host.cancel()
        assertEquals(Readiness.Idle, s.vm.host.readiness.value)
        // writing on does not start it again
        s.vm.writing()
        assertEquals(Readiness.Idle, s.vm.host.readiness.value)
        advanceTimeBy(60_000)
        assertEquals(Readiness.Idle, s.vm.host.readiness.value)
        assertTrue(s.runtime.inMemory.isEmpty())
        assertIs<ModelStatus.Installed>(s.app.models.statusOf("chat"))
        // sending does
        s.vm.send("Hello")
        s.vm.busy.first { !it }
        assertEquals(MessageRole.Assistant, s.vm.conversation.value.messages.last().role)
    }

    @Test
    fun stoppingAMessageThatWaitsForItsModelGivesItBack() = runTest {
        val s = reopened(listOf("chat"), lastModel = "chat")
        s.vm.send("Hello")
        advanceTimeBy(1_000)
        assertTrue(s.vm.busy.value)
        s.vm.stop()
        s.vm.busy.first { !it }
        assertEquals("Hello", s.vm.takeReturned()?.text)
        assertTrue(s.vm.conversation.value.messages.isEmpty())
        assertTrue(s.vm.history.value.isEmpty())
        advanceTimeBy(60_000)
        assertTrue(s.runtime.inMemory.isEmpty())
    }

    @Test
    fun askingAgainForAStoppedModelKeepsWhatWasLoaded() = runTest {
        val s = reopened(listOf("chat"), lastModel = "chat")
        s.vm.host.load()
        advanceTimeBy(1_000)
        s.vm.host.cancel()
        advanceTimeBy(1_000)
        s.vm.host.load()
        s.vm.host.readiness.first { it is Readiness.Ready }
        assertEquals(listOf("chat@latest"), s.runtime.loads)
        assertEquals(emptyList(), s.runtime.unloads)
    }

    @Test
    fun withSeveralModelsTheUserChoosesBeforeTheFirstMessage() = runTest {
        val s = reopened(listOf("chat", "vision"), lastModel = "chat")
        s.vm.writing()
        assertEquals(Readiness.Idle, s.vm.host.readiness.value)
        s.vm.send("Hello")
        assertNotNull(s.vm.choosing.value)
        assertEquals(emptyList(), s.runtime.loads)
        assertEquals(listOf("chat", "vision"), s.vm.host.installed.map { it.id })
        // closing the window gives the message back
        s.vm.cancelChoosing()
        assertEquals("Hello", s.vm.takeReturned()?.text)
        s.vm.send("Hello")
        s.vm.chooseModel("vision")
        s.vm.busy.first { it }
        s.vm.busy.first { !it }
        assertEquals(MessageRole.Assistant, s.vm.conversation.value.messages.last().role)
        assertEquals("vision", s.vm.conversation.value.modelId)
        assertEquals(listOf("vision@latest"), s.runtime.loads)
        // chosen once: the next message goes straight to it
        s.vm.send("And again")
        assertNull(s.vm.choosing.value)
    }

    @Test
    fun theDefaultModelOfSettingsIsAChoice() = runTest {
        val s = reopened(listOf("chat", "vision"), lastModel = "chat", defaultModel = "vision")
        s.vm.send("Hello")
        assertNull(s.vm.choosing.value)
        s.vm.busy.first { !it }
        assertEquals(listOf("vision@latest"), s.runtime.loads)
    }

    @Test
    fun pickingAnotherModelLoadsItOnceTheFirstLeftTheMemory() = runTest {
        val s = reopened(listOf("chat", "vision"), lastModel = "chat")
        s.vm.pickModel("chat")
        s.vm.host.readiness.first { it is Readiness.Ready }
        s.vm.pickModel("vision")
        s.vm.host.readiness.first { it is Readiness.Preparing }
        s.vm.host.readiness.first { it is Readiness.Ready }
        assertEquals(setOf("vision@latest"), s.runtime.inMemory)
        // and while the first is still loading
        s.vm.pickModel("chat")
        advanceTimeBy(1_000)
        s.vm.pickModel("vision")
        s.vm.host.readiness.first { it is Readiness.Preparing }
        s.vm.host.readiness.first { it is Readiness.Ready }
        assertEquals(setOf("vision@latest"), s.runtime.inMemory)
        assertEquals(1, s.runtime.most)
    }

    @Test
    fun onAndroidAutoIsTheProcessor() = runTest {
        for ((os, device) in listOf(Os.Android to Device.Cpu, Os.Ios to Device.Auto, Os.Desktop to Device.Auto)) {
            val app = TestApp(backgroundScope, platform = TestPlatform(os = os)).start()
            assertEquals(device, app.models.ensureOptions(app.catalog.entry("chat")!!).device)
        }
    }
}
