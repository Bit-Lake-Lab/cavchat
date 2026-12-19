package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.engine.serve.ChatAccumulator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
