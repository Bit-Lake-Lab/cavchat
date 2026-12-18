package com.bitlakelab.iagallery

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.bitlakelab.iagallery.feature.chat.ChatMessageRecord
import com.bitlakelab.iagallery.feature.chat.MessageRole
import com.bitlakelab.iagallery.ui.chat.MessageList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Streaming keeps the newest line in view until the user scrolls back; then the list stays put. */
@OptIn(ExperimentalTestApi::class)
class MessageListScrollTest {
    private fun SemanticsNodeInteraction.range() = fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
    private fun SemanticsNodeInteraction.atEnd() = range().let { it.value() >= it.maxValue() - 1f }

    @Test
    fun followsTheAnswerUntilTheUserScrollsUp() = runComposeUiTest {
        val user = ChatMessageRecord(id = "u", role = MessageRole.User, text = "Tell me a long story")
        var answer by mutableStateOf("")
        setContent {
            MessageList(
                listOf(user, ChatMessageRecord(id = "a", role = MessageRole.Assistant, text = answer)),
                busy = true, readMedia = { null }, modifier = Modifier.width(400.dp).height(300.dp),
            )
        }
        val list = onNodeWithTag("messages")
        // scrolling up while everything fits does not stop the following
        list.performMouseInput { scroll(-10f) }
        fun grow(lines: Int) {
            answer += (1..lines).joinToString("") { "Line ${answer.length + it} of the story goes on.\n\n" }
        }
        repeat(6) {
            grow(4)
            waitUntil(timeoutMillis = 5_000) { list.atEnd() }
        }
        assertTrue(list.range().maxValue() > 300f, "taller than the viewport: ${list.range()}")
        // the user scrolls back up: the list stops following
        list.performMouseInput { scroll(-10f) }
        waitForIdle()
        val held = list.range().value()
        assertTrue(!list.atEnd(), "scrolled back")
        grow(8)
        waitUntil(timeoutMillis = 5_000) { list.range().maxValue() > held + 50f }
        assertEquals(held, list.range().value(), "stays where the user put it")
        // the button brings it back and following resumes
        onNodeWithTag("scroll-to-bottom").performClick()
        waitUntil(timeoutMillis = 5_000) { list.atEnd() }
        grow(4)
        waitUntil(timeoutMillis = 5_000) { list.atEnd() }
    }
}
