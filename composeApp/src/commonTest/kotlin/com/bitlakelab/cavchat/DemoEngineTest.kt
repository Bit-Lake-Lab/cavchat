package com.bitlakelab.cavchat

import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.cavs.mesh.ToolSpec
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DemoEngineTest {
    private fun user(text: String) = ChatMessage(Role.User, listOf(Part.Text(text)))

    @Test
    fun ensureReportsProgressThenReady() = runTest {
        val dir = TestPlatform().dataDir
        val demo = FakeMeshClient(Files.join(dir, "demo.json"), tokenDelayMs = 0, stepDelayMs = 0)
        val events = demo.ensure("m@1").toList()
        assertTrue(events.any { it is EnsureEvent.Progress && it.phase == "fetch" })
        assertTrue(events.last() is EnsureEvent.Ready)
        assertEquals(listOf("m@1"), demo.installed().map { it.model })
        // installed state persists
        assertEquals(1, FakeMeshClient(Files.join(dir, "demo.json")).installed().size)
        assertTrue(demo.remove("m@1") > 0)
        assertTrue(demo.installed().isEmpty())
    }

    @Test
    fun streamsTextThatAddsUpToTheResponse() = runTest {
        val demo = FakeMeshClient(null, tokenDelayMs = 0, stepDelayMs = 0)
        val events = demo.chatStream("m", ChatRequest(listOf(user("hello there")))).toList()
        val streamed = events.filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text }
        val done = events.last() as ChatEvent.Done
        assertEquals(done.response.text, streamed)
        assertTrue(streamed.contains("hello there"))
        assertEquals("stop", done.response.finishReason)
        assertTrue(done.response.completionTokens > 0)
    }

    @Test
    fun honoursMaxTokens() = runTest {
        val demo = FakeMeshClient(null, tokenDelayMs = 0, stepDelayMs = 0)
        val done = demo.chatStream("m", ChatRequest(listOf(user("x")), maxTokens = 3)).filterIsInstance<ChatEvent.Done>().first()
        assertEquals(3, done.response.completionTokens)
        assertEquals("length", done.response.finishReason)
    }

    @Test
    fun callsTheMatchingTool() = runTest {
        val demo = FakeMeshClient(null, tokenDelayMs = 0, stepDelayMs = 0)
        val tools = listOf(
            ToolSpec("turn_on_flashlight", "Turns the flashlight on", """{"type":"object","properties":{}}"""),
            ToolSpec("send_email", "Send an email", """{"type":"object","properties":{"to":{"type":"string"}},"required":["to"]}"""),
        )
        val r = demo.chat("m", ChatRequest(listOf(user("please send an email to bob")), tools = tools))
        assertEquals("tool_calls", r.finishReason)
        assertEquals("send_email", r.toolCalls.single().name)
        assertTrue(r.toolCalls.single().argumentsJson.contains("\"to\""))
    }

    @Test
    fun aRuntimeThatCannotOpenMakesEveryCallSayWhy() = runTest {
        val platform = TestPlatform()
        val settings = SettingsRepository(platform)
        val m = EngineManager(settings, platform, backgroundScope, openRuntime = { error("no runtime here") })
        assertEquals("unavailable", m.state.value.kind)
        assertEquals("no runtime here", m.state.value.failure)
        assertFalse(m.state.value.available)
        val e = assertFailsWith<com.bitlakelab.cavs.mesh.CavsMeshException> { m.client.installed() }
        assertEquals("no runtime here", e.message)
    }
}
