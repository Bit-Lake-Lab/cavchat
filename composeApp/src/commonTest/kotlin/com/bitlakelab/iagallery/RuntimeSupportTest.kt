package com.bitlakelab.iagallery

import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.iagallery.catalog.Capability
import com.bitlakelab.iagallery.engine.DemoMeshClient
import com.bitlakelab.iagallery.engine.MeshClient
import com.bitlakelab.iagallery.engine.RuntimeSupport
import com.bitlakelab.iagallery.feature.chat.ChatFeatures
import com.bitlakelab.iagallery.feature.chat.ConversationStore
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.ui.chat.ChatViewModel
import com.bitlakelab.iagallery.ui.chat.PendingAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A runtime that runs text but refuses images, as the runtime does before it has vision. */
private class TextOnly(private val demo: DemoMeshClient = DemoMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1)) : MeshClient by demo {
    override val kind = "mesh"
    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> =
        if (request.messages.any { m -> m.parts.any { it is Part.Image } }) {
            flow { throw CavsMeshException("MESH-E-UNSUPPORTED", "this model does not take images") }
        } else {
            demo.chatStream(model, request)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeSupportTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun recognisesUnsupported() {
        assertTrue(RuntimeSupport.isUnsupported(CavsMeshException("MESH-E-UNSUPPORTED", "x")))
        assertTrue(RuntimeSupport.isUnsupported(IllegalStateException("image input is not supported by this engine")))
        assertTrue(RuntimeSupport.isUnsupported(CavsMeshException("MESH-E-INVALID", "invalid: request: invalid type: sequence, expected a string")))
        assertFalse(RuntimeSupport.isUnsupported(CavsMeshException("MESH-E-IO", "connection refused")))
    }

    @Test
    fun anImageTheRuntimeRefusesMarksTheModelAndTextStillWorks() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val app = TestApp(backgroundScope, runtime = { TextOnly() }).start()
        val vision = app.catalog.entry("vision")!!
        app.models.download(vision)
        val support = RuntimeSupport()
        val vm = ChatViewModel(
            ChatFeatures.askImage, "vision", app.engines, app.models, app.catalog, app.settings,
            ConversationStore(app.platform), support = support,
        )
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }
        assertTrue(support.supports(vision, Capability.IMAGE))

        vm.send("What is this?", listOf(PendingAttachment(PendingAttachment.Kind.Image, "x.jpg", "image/jpeg", byteArrayOf(1, 2, 3))))
        vm.busy.first { !it }
        val answer = vm.conversation.value.messages.last()
        assertTrue(answer.error!!.contains("not supported by this model yet"), answer.error)
        assertFalse(support.supports(vision, Capability.IMAGE))

        // the conversation goes on in text: the refused image is left out of the next request
        vm.send("And in words?")
        vm.busy.first { !it }
        assertNull(vm.conversation.value.messages.last().error)
        assertEquals("stop", vm.conversation.value.messages.last().finishReason)
    }
}
