package com.bitlakelab.iagallery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.bitlakelab.iagallery.ui.common.EnterSendTextField
import kotlin.test.Test
import kotlin.test.assertEquals

/** The real text field on the desktop: Enter sends, Shift+Enter breaks the line. */
@OptIn(ExperimentalTestApi::class)
class EnterSendFieldTest {
    @Test
    fun enterSendsAndShiftEnterBreaksTheLine() = runComposeUiTest {
        var text by mutableStateOf("")
        val sent = mutableListOf<String>()
        setContent {
            EnterSendTextField(
                value = text, onValueChange = { text = it },
                onSend = { sent += text; text = "" }, canSend = text.isNotBlank(),
                modifier = Modifier.testTag("field"),
            )
        }
        val field = onNodeWithTag("field")
        field.performClick()
        field.performTextInput("first line")
        field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        field.performTextInput("second")
        waitForIdle()
        assertEquals("first line\nsecond", text)
        assertEquals(emptyList(), sent)

        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("first line\nsecond"), sent)
        assertEquals("", text)

        // nothing to send: Enter neither sends nor adds a line break
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(1, sent.size)
        assertEquals("", text)
    }
}
