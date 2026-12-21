package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.engine.serve.ChatAccumulator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatAccumulatorTest {
    private fun text(t: String) = Json.parseToJsonElement("""{"choices":[{"delta":{"content":"$t"}}]}""").jsonObject
    private fun usage(completion: Int) = Json.parseToJsonElement("""{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":$completion}}""").jsonObject

    private fun answer(vararg chunks: Pair<Long, JsonObject>, totalMs: Long) =
        ChatAccumulator().apply { chunks.forEach { (at, o) -> add(o, at) } }.response(totalMs, "cavs-mesh").timings

    @Test
    fun theDecodeSpeedIsTimedFromTheFirstTokenToTheLast() {
        // 4 tokens, the last 3 over 30 ms: 100 tokens/s
        val t = answer(500L to text("a"), 510L to text("b"), 520L to text("c"), 530L to text("d"), 531L to usage(4), totalMs = 540)
        assertEquals(500, t.ttftMs)
        assertEquals(100.0, t.decodeTps, 0.01)
    }

    @Test
    fun anAnswerThatArrivesAtOnceHasNoSpeed() {
        // held back by the runtime and sent together: timing it would say thousands of tokens/s
        assertEquals(0.0, answer(1380L to text("Ze"), 1380L to text("bra"), 1381L to usage(3), totalMs = 1381).decodeTps)
        // one token: nothing to time
        assertEquals(0.0, answer(200L to text("42"), 201L to usage(1), totalMs = 202).decodeTps)
    }

    private fun chunk(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun anAnswerTheRuntimeCorrectsAtTheEndIsTheCorrectedOne() {
        // a model that closes its thoughts twice (LFM2.5 Thinking): serve split at the first close
        // while streaming, then sends the whole answer with finish_reason
        val acc = ChatAccumulator()
        val streamed = listOf(
            chunk("""{"choices":[{"delta":{"reasoning_content":"17 + 25 is 42."}}]}"""),
            chunk("""{"choices":[{"delta":{"content":"42\n\nWait, just the number."}}]}"""),
            chunk("""{"choices":[{"delta":{"content":"</think>\n\n42"}}]}"""),
        ).mapNotNull { acc.add(it, 100) }
        assertEquals(listOf("42\n\nWait, just the number.", "</think>\n\n42"), streamed)
        val added = acc.add(
            chunk(
                """{"choices":[{"delta":{},"finish_reason":"stop","message":{"role":"assistant","content":"42",""" +
                    """"reasoning_content":"17 + 25 is 42.</think>42\n\nWait, just the number."}}]}""",
            ),
            110,
        )
        assertNull(added)
        val r = acc.response(120, "cavs-mesh")
        assertEquals("42", r.text)
        assertEquals("17 + 25 is 42.</think>42\n\nWait, just the number.", r.reasoning)
        assertEquals("stop", r.finishReason)
    }

    @Test
    fun aFinishChunkWithoutADeltaStillCarriesTheCorrection() {
        val acc = ChatAccumulator()
        acc.add(chunk("""{"choices":[{"delta":{"content":"a</think>b"}}]}"""), 100)
        acc.add(chunk("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"b","reasoning_content":"a"}}]}"""), 110)
        val r = acc.response(120, "cavs-mesh")
        assertEquals("b", r.text)
        assertEquals("a", r.reasoning)
    }

    @Test
    fun aStreamWithoutACorrectionIsWhatWasStreamed() {
        // older serves never send the message, nor does a stream that needed no correction
        val acc = ChatAccumulator()
        acc.add(chunk("""{"choices":[{"delta":{"reasoning_content":"think"}}]}"""), 100)
        acc.add(chunk("""{"choices":[{"delta":{"content":"Hello"}}]}"""), 105)
        acc.add(chunk("""{"choices":[{"delta":{},"finish_reason":"stop"}]}"""), 110)
        val r = acc.response(120, "cavs-mesh")
        assertEquals("Hello", r.text)
        assertEquals("think", r.reasoning)
    }
}
