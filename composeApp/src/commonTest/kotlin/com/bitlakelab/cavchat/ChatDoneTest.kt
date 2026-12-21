package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.chat.MessageStats
import com.bitlakelab.cavchat.feature.chat.RunUpdate
import com.bitlakelab.cavchat.feature.chat.doneWith
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.Timings
import com.bitlakelab.cavs.mesh.ToolCall
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What a chat message holds once its answer is done, after what was streamed. */
class ChatDoneTest {
    private val streamed = ChatMessageRecord(role = MessageRole.Assistant, text = "42\n\nWait, just the number.</think>\n\n42")

    private fun done(text: String, reasoning: String?, calls: List<ToolCall> = emptyList(), finish: String = "stop") = RunUpdate.Done(
        ChatResponse(
            text = text, reasoning = reasoning, toolCalls = calls, finishReason = finish, promptTokens = 10, completionTokens = 20,
            timings = Timings(0, 0, 0, 0, 0.0, 0.0, 0), engine = "cavs-mesh", device = "", rawJson = "",
        ),
        MessageStats(ttftMs = 1, prefillMs = 1, decodeMs = 1, latencyMs = 2, prefillTps = 0.0, decodeTps = 0.0, promptTokens = 10, completionTokens = 20),
    )

    @Test
    fun anAnswerTheRuntimeCorrectedAtTheEndIsTheCorrectedOne() {
        val m = streamed.doneWith(done("42", "17 + 25 is 42.</think>42\n\nWait, just the number."))
        assertEquals("42", m.text)
        assertEquals("17 + 25 is 42.</think>42\n\nWait, just the number.", m.reasoning)
        assertEquals("stop", m.finishReason)
    }

    @Test
    fun anAnswerThatIsAllThoughtsHasNoTextNotTheStreamedOne() {
        // the chat shows its Thinking section and no answer, rather than thoughts as the answer
        val m = streamed.doneWith(done("", "17 + 25 is 42.</think>Wait, just the number.", finish = "length"))
        assertEquals("", m.text)
        assertEquals("17 + 25 is 42.</think>Wait, just the number.", m.reasoning)
        assertEquals("length", m.finishReason)
    }

    @Test
    fun aResponseThatCarriesNeitherKeepsWhatWasStreamed() {
        // a runtime whose final response leaves the text out: the streamed text is the answer
        val calls = listOf(ToolCall("call_0", "run_js", "{}"))
        val m = ChatMessageRecord(role = MessageRole.Assistant, text = "Hello").doneWith(done("", null, calls))
        assertEquals("Hello", m.text)
        assertNull(m.reasoning)
        assertEquals(listOf("run_js"), m.toolCalls.map { it.name })
        assertEquals(20, m.stats?.completionTokens)
    }
}
