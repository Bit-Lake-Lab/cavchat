package com.bitlakelab.iagallery.ui.common

import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material3.OutlinedTextFieldDefaults

/** True when [this] key event comes from a physical keyboard (not a soft keyboard's injected key). */
expect fun KeyEvent.fromHardwareKeyboard(): Boolean

/** Shortcuts take ⌘ on Apple platforms and Ctrl elsewhere. */
expect val shortcutUsesMeta: Boolean

/** A phone or tablet: no hover, so actions that appear on hover elsewhere stay visible. */
expect val touchFirst: Boolean

/** What a key press does in a chat composer. */
enum class EnterAction { Send, NewLine, None }

object ComposerKeys {
    /**
     * Enter sends and Shift+Enter (or Alt+Enter) breaks the line, on a physical keyboard. A soft
     * keyboard's Enter keeps breaking the line, as in the big chat apps: it reaches the field as
     * text, or as a key the platform marks as soft, and is left alone.
     */
    fun enterAction(isEnter: Boolean, keyDown: Boolean, shift: Boolean, alt: Boolean, hardware: Boolean): EnterAction = when {
        !isEnter || !hardware || !keyDown -> EnterAction.None
        shift || alt -> EnterAction.NewLine
        else -> EnterAction.Send
    }

    fun enterAction(e: KeyEvent): EnterAction = enterAction(
        isEnter = e.key == Key.Enter || e.key == Key.NumPadEnter,
        keyDown = e.type == KeyEventType.KeyDown,
        shift = e.isShiftPressed, alt = e.isAltPressed,
        hardware = e.fromHardwareKeyboard(),
    )

    /** True when [new] is [old] with one line break typed at the cursor. */
    fun isTypedNewLine(old: TextFieldValue, new: TextFieldValue): Boolean {
        val at = new.selection.min - 1
        return new.text.length == old.text.length + 1 && at >= 0 && new.text[at] == '\n' &&
            new.text.removeRange(at, at + 1) == old.text
    }

    /** [value] with a line break in place of its selection. */
    fun insertNewLine(value: TextFieldValue): TextFieldValue {
        val s = value.selection
        val text = value.text.replaceRange(s.min, s.max, "\n")
        return TextFieldValue(text, TextRange(s.min + 1))
    }
}

/**
 * The text of a chat input and what its keys do: a physical keyboard's Enter calls send (when
 * there is something to send) and Shift+Enter inserts a line break at the cursor. Enter never adds a
 * line break of its own. Soft keyboards keep their Enter.
 */
@Stable
class EnterSendState(initial: String) {
    /** A TextFieldValue so Shift+Enter can put the line break at the cursor. */
    var field by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        private set

    // set when Enter was taken: a platform that still types the line break for it is ignored once
    private var enterTaken = false

    /** Follows a text changed from outside (cleared after sending, a dictation appended). */
    fun sync(value: String) {
        if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    }

    fun onValueChange(new: TextFieldValue, onText: (String) -> Unit) {
        val drop = enterTaken && ComposerKeys.isTypedNewLine(field, new)
        enterTaken = false
        if (drop) return
        val changed = new.text != field.text
        field = new
        if (changed) onText(new.text)
    }

    fun onKey(e: KeyEvent, canSend: Boolean, send: () -> Unit, onText: (String) -> Unit): Boolean =
        when (ComposerKeys.enterAction(e)) {
            EnterAction.Send -> { enterTaken = true; if (canSend) send(); true }
            EnterAction.NewLine -> { field = ComposerKeys.insertNewLine(field); onText(field.text); true }
            EnterAction.None -> {
                if (e.type == KeyEventType.KeyDown && e.key != Key.Enter && e.key != Key.NumPadEnter) enterTaken = false
                false
            }
        }
}

@Composable
fun rememberEnterSendState(value: String): EnterSendState {
    val state = remember { EnterSendState(value) }
    state.sync(value)
    return state
}

/** An outlined multi-line field with [EnterSendState]'s keys: Enter sends, Shift+Enter breaks the line. */
@Composable
fun EnterSendTextField(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    canSend: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: (@Composable () -> Unit)? = null,
    label: (@Composable () -> Unit)? = null,
    minLines: Int = 1,
    maxLines: Int = 6,
    shape: Shape = OutlinedTextFieldDefaults.shape,
) {
    val state = rememberEnterSendState(value)
    val send by rememberUpdatedState(onSend)
    val sendable by rememberUpdatedState(canSend)
    val onText by rememberUpdatedState(onValueChange)
    OutlinedTextField(
        value = state.field,
        onValueChange = { state.onValueChange(it, onText) },
        modifier = modifier.onPreviewKeyEvent { e -> state.onKey(e, sendable, send, onText) },
        enabled = enabled, placeholder = placeholder, label = label,
        minLines = minLines, maxLines = maxLines, shape = shape,
    )
}

/** App-wide keyboard shortcuts (desktop, and tablets or phones with a keyboard). */
enum class Shortcut { NewChat, SearchChats, Stop }

object Shortcuts {
    private val handlers = mutableListOf<(Shortcut) -> Boolean>()

    /** ⌘/Ctrl+N new chat, ⌘/Ctrl+K search chats, Esc stops a running answer. */
    fun match(key: Key, keyDown: Boolean, ctrl: Boolean, meta: Boolean, shift: Boolean, alt: Boolean, useMeta: Boolean = shortcutUsesMeta): Shortcut? {
        if (!keyDown) return null
        val primary = if (useMeta) meta && !ctrl else ctrl && !meta
        return when {
            key == Key.Escape && !ctrl && !meta && !shift && !alt -> Shortcut.Stop
            primary && !shift && !alt && key == Key.N -> Shortcut.NewChat
            primary && !shift && !alt && key == Key.K -> Shortcut.SearchChats
            else -> null
        }
    }

    /** Hands a key event to the newest screen that takes the shortcut; true when one did. */
    fun dispatch(e: KeyEvent): Boolean {
        val s = match(e.key, e.type == KeyEventType.KeyDown, e.isCtrlPressed, e.isMetaPressed, e.isShiftPressed, e.isAltPressed) ?: return false
        return handle(s)
    }

    fun handle(s: Shortcut): Boolean = handlers.toList().asReversed().any { it(s) }

    internal fun register(h: (Shortcut) -> Boolean) { handlers.add(h) }
    internal fun unregister(h: (Shortcut) -> Boolean) { handlers.remove(h) }
}

/** Takes app shortcuts while this composable is shown; [handler] returns true when it used one. */
@Composable
fun ShortcutHandler(handler: (Shortcut) -> Boolean) {
    val current by rememberUpdatedState(handler)
    DisposableEffect(Unit) {
        val h: (Shortcut) -> Boolean = { current(it) }
        Shortcuts.register(h)
        onDispose { Shortcuts.unregister(h) }
    }
}
