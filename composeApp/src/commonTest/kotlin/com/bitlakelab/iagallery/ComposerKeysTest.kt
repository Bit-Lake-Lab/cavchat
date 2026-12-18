package com.bitlakelab.iagallery

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.bitlakelab.iagallery.ui.common.ComposerKeys
import com.bitlakelab.iagallery.ui.common.EnterAction
import com.bitlakelab.iagallery.ui.common.Shortcut
import com.bitlakelab.iagallery.ui.common.Shortcuts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ComposerKeysTest {
    private fun enter(down: Boolean = true, shift: Boolean = false, alt: Boolean = false, hardware: Boolean = true, isEnter: Boolean = true) =
        ComposerKeys.enterAction(isEnter, down, shift, alt, hardware)

    @Test
    fun enterSendsAndShiftEnterBreaksTheLine() {
        assertEquals(EnterAction.Send, enter())
        assertEquals(EnterAction.NewLine, enter(shift = true))
        assertEquals(EnterAction.NewLine, enter(alt = true))
    }

    @Test
    fun softKeyboardsAndOtherKeysAreLeftAlone() {
        assertEquals(EnterAction.None, enter(hardware = false))
        assertEquals(EnterAction.None, enter(hardware = false, shift = true))
        assertEquals(EnterAction.None, enter(down = false))
        assertEquals(EnterAction.None, enter(isEnter = false))
    }

    @Test
    fun newLineReplacesTheSelection() {
        val v = ComposerKeys.insertNewLine(TextFieldValue("hello world", TextRange(5, 6)))
        assertEquals("hello\nworld", v.text)
        assertEquals(TextRange(6), v.selection)
        val end = ComposerKeys.insertNewLine(TextFieldValue("hi", TextRange(2)))
        assertEquals("hi\n", end.text)
        assertEquals(TextRange(3), end.selection)
    }

    @Test
    fun aTypedLineBreakIsRecognised() {
        val old = TextFieldValue("ab", TextRange(1))
        assertEquals(true, ComposerKeys.isTypedNewLine(old, TextFieldValue("a\nb", TextRange(2))))
        assertEquals(true, ComposerKeys.isTypedNewLine(TextFieldValue(""), TextFieldValue("\n", TextRange(1))))
        assertEquals(false, ComposerKeys.isTypedNewLine(old, TextFieldValue("axb", TextRange(2))))
        assertEquals(false, ComposerKeys.isTypedNewLine(old, TextFieldValue("ab\n\n", TextRange(4))))
    }

    @Test
    fun shortcutsUseCommandOnAppleAndCtrlElsewhere() {
        fun m(key: Key, ctrl: Boolean = false, meta: Boolean = false, shift: Boolean = false, useMeta: Boolean, down: Boolean = true) =
            Shortcuts.match(key, down, ctrl, meta, shift, alt = false, useMeta = useMeta)
        assertEquals(Shortcut.NewChat, m(Key.N, meta = true, useMeta = true))
        assertEquals(Shortcut.SearchChats, m(Key.K, meta = true, useMeta = true))
        assertNull(m(Key.N, ctrl = true, useMeta = true))
        assertEquals(Shortcut.NewChat, m(Key.N, ctrl = true, useMeta = false))
        assertEquals(Shortcut.SearchChats, m(Key.K, ctrl = true, useMeta = false))
        assertNull(m(Key.K, meta = true, useMeta = false))
        assertNull(m(Key.N, meta = true, shift = true, useMeta = true))
        assertEquals(Shortcut.Stop, m(Key.Escape, useMeta = true))
        assertNull(m(Key.Escape, useMeta = true, down = false))
        assertNull(m(Key.N, useMeta = true))
    }

    @Test
    fun theNewestHandlerTakesTheShortcutFirst() {
        val seen = mutableListOf<String>()
        val older: (Shortcut) -> Boolean = { seen += "older"; true }
        val newer: (Shortcut) -> Boolean = { seen += "newer"; it == Shortcut.Stop }
        Shortcuts.register(older); Shortcuts.register(newer)
        try {
            assertEquals(true, Shortcuts.handle(Shortcut.Stop))
            assertEquals(listOf("newer"), seen)
            seen.clear()
            assertEquals(true, Shortcuts.handle(Shortcut.NewChat))
            assertEquals(listOf("newer", "older"), seen)
        } finally {
            Shortcuts.unregister(older); Shortcuts.unregister(newer)
        }
    }
}
