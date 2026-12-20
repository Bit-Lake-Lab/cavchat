package com.bitlakelab.cavchat.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Message text too long to lay out at once. Text layout takes the whole string on every measure
 * and draw (Android copies it through JNI each time), so a message of a few megabytes blocks the
 * main thread for as long as it stays on screen. Past [INLINE_LIMIT] characters a message shows
 * its start in place, and [LongTextMore] opens the whole of it in a reader that lays out only the
 * pieces on screen.
 */
object LongText {
    /** Characters a message shows in place. */
    const val INLINE_LIMIT = 20_000

    /** The most characters one piece of the reader holds. */
    const val PIECE = 4_000

    fun isLong(text: String) = text.length > INLINE_LIMIT

    /** [text] itself when it is short; else its start, cut at a line break near the limit (without it: no empty line under it). */
    fun shown(text: String, limit: Int = INLINE_LIMIT): String =
        if (text.length <= limit) text else text.substring(0, end(text, 0, limit)).trimEnd('\n', '\r')

    /** The pieces [text] is read in, in order and covering all of it: at most [size] characters each. */
    fun pieces(text: String, size: Int = PIECE): List<IntRange> {
        val out = ArrayList<IntRange>(text.length / size + 1)
        var start = 0
        while (start < text.length) {
            val end = if (text.length - start <= size) text.length else end(text, start, size)
            out += start until end
            start = end
        }
        return out
    }

    /**
     * Where a piece of at most [size] characters from [start] ends: after the last line break in
     * its second half, else at the size, but never between the two halves of a surrogate pair.
     * The search stops at the half, so one huge line is still cut in linear time.
     */
    private fun end(text: String, start: Int, size: Int): Int {
        val hard = start + size
        var i = hard - 1
        while (i >= start + size / 2) {
            if (text[i] == '\n') return i + 1
            i--
        }
        return if (text[hard - 1].isHighSurrogate()) hard - 1 else hard
    }
}

/** The part of [text] a message shows in place: all of a short text, the start of a long one. */
@Composable
fun rememberShownText(text: String): String = remember(text) { LongText.shown(text) }

/**
 * Under a message shown cut short: its length and a button that opens the whole [text] in a
 * reader, drawn with [style]. Nothing for a message shown whole.
 */
@Composable
fun LongTextMore(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    if (!LongText.isLong(text)) return
    var reading by rememberSaveable { mutableStateOf(false) }
    Row(modifier.testTag("long-text-more"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Shortened · ${grouped(text.length)} characters",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
        )
        TextButton(onClick = { reading = true }, modifier = Modifier.testTag("long-text-show-all")) { Text("Show all") }
    }
    if (reading) LongTextReader(text, style, onDismiss = { reading = false })
}

@Composable
private fun LongTextReader(text: String, style: TextStyle, onDismiss: () -> Unit) {
    val pieces = remember(text) { LongText.pieces(text) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("long-text-reader"), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Whole message", style = MaterialTheme.typography.titleMedium)
                        Text("${grouped(text.length)} characters", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Close") }
                }
                HorizontalDivider()
                // one item per piece: only the pieces on screen are laid out; a piece cut after a line
                // break drops it, as the next item starts on a new line anyway
                LazyColumn(Modifier.fillMaxSize().testTag("long-text-pieces"), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                    items(pieces.size) { i ->
                        val r = pieces[i]
                        SelectionContainer {
                            Text(text.substring(r.first, r.last + 1).removeSuffix("\n"), style = style, modifier = Modifier.testTag("long-text-piece"))
                        }
                    }
                }
            }
        }
    }
}

/** [n] with its thousands grouped: 2,500,037. */
internal fun grouped(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
