package com.bitlakelab.cavchat

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.ui.chat.MessageList
import com.bitlakelab.cavchat.ui.common.LongText
import kotlin.test.Test
import kotlin.test.assertTrue

/** A message of megabytes shows its start in the list and opens whole in a reader that lays out only what is on screen. */
@OptIn(ExperimentalTestApi::class)
class LongMessageUiTest {
    private val huge = buildString { var n = 0; while (length < 2_500_000) append("Line ${n++} of the pasted log.\n") } + "The last line."

    private fun androidx.compose.ui.test.ComposeUiTest.laidOutCharacters() =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
            .sumOf { node -> node.config[SemanticsProperties.Text].sumOf { it.length } }

    private fun androidx.compose.ui.test.ComposeUiTest.count(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun aHugeMessageShowsItsStartAndOpensWhole() = runComposeUiTest {
        setContent {
            MessageList(
                listOf(ChatMessageRecord(id = "u", role = MessageRole.User, text = huge)),
                busy = false, readMedia = { null }, modifier = Modifier.width(500.dp).height(700.dp),
            )
        }
        waitForIdle()
        assertTrue(laidOutCharacters() <= LongText.INLINE_LIMIT + 200, "the list lays out the start only: ${laidOutCharacters()}")
        onNodeWithText("Shortened · 2,500,", substring = true).assertExists()

        onNodeWithTag("long-text-show-all").performClick()
        onNodeWithTag("long-text-reader").assertExists()
        onNodeWithText("Whole message").assertExists()
        val open = count("long-text-piece")
        assertTrue(open in 1..20, "the reader composes the pieces on screen, not ${LongText.pieces(huge).size}: $open")
        onNodeWithTag("long-text-pieces").performScrollToIndex(LongText.pieces(huge).lastIndex)
        onNodeWithText("The last line.", substring = true).assertExists()
        assertTrue(count("long-text-piece") <= 20, "still only the pieces on screen")

        onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Close"))).performClick()
        waitForIdle()
        assertTrue(count("long-text-reader") == 0, "the reader closes")
    }

    @Test
    fun aHugeAnswerIsShortenedToo() = runComposeUiTest {
        setContent {
            MessageList(
                listOf(
                    ChatMessageRecord(id = "u", role = MessageRole.User, text = "Paste the log back"),
                    ChatMessageRecord(id = "a", role = MessageRole.Assistant, text = huge),
                ),
                busy = false, readMedia = { null }, modifier = Modifier.width(500.dp).height(700.dp),
            )
        }
        waitForIdle()
        assertTrue(laidOutCharacters() <= LongText.INLINE_LIMIT + 500, "the answer lays out its start only: ${laidOutCharacters()}")
    }
}
