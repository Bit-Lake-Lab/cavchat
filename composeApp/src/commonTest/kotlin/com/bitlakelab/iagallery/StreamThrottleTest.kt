package com.bitlakelab.iagallery

import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.iagallery.engine.DemoMeshClient
import com.bitlakelab.iagallery.feature.chat.RunUpdate
import com.bitlakelab.iagallery.feature.chat.run
import com.bitlakelab.iagallery.platform.Files
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamThrottleTest {
    private val request = ChatRequest(messages = listOf(ChatMessage(Role.User, listOf(Part.Text("Tell me about rainbows")))))

    @Test
    fun aFastStreamIsHandedOnInBatchesAndNothingIsLost() = runTest {
        val demo = DemoMeshClient(Files.join(TestPlatform().dataDir, "demo.json"), tokenDelayMs = 0, stepDelayMs = 0)
        val all = demo.run("m@1", request, textUpdateMs = 0).toList()
        val batched = demo.run("m@1", request, textUpdateMs = 60_000).toList()
        val perToken = all.filterIsInstance<RunUpdate.Text>()
        val texts = batched.filterIsInstance<RunUpdate.Text>()
        assertTrue(perToken.size > 3, "the demo answer has several tokens")
        // the first piece at once, then the rest just before Done
        assertEquals(2, texts.size)
        assertEquals(perToken.first().soFar, texts.first().soFar)
        assertEquals(perToken.last().soFar, texts.last().soFar)
        assertTrue(batched.last() is RunUpdate.Done)
    }
}
