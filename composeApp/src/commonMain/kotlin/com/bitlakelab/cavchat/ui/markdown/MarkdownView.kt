package com.bitlakelab.cavchat.ui.markdown

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.bitlakelab.cavchat.platform.rememberClipboard
import com.bitlakelab.cavchat.ui.theme.CodeStyle

private const val CARET = "▍"

/** What the chat offers on a block: a file made from it. Null: nothing (a document's own text). */
@Immutable
class BlockActions(
    /** A code block's language and text, opened as a file. */
    val onCode: (String, String) -> Unit,
    /** Whether [onCode] can run this one: the button says so. */
    val runs: (String, String) -> Boolean,
    val onTable: (MdTable) -> Unit,
)

val LocalBlockActions = compositionLocalOf<BlockActions?> { null }

/**
 * A chat answer's Markdown, drawn with the app's type and colours. The text is parsed on each
 * change (one pass, cheap at a few updates a second) and each block is its own composable, so a
 * streaming answer redraws only its last block. With [streaming], a caret follows the text.
 */
@Composable
fun MarkdownView(
    text: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val blocks = remember(text) { MarkdownParser.parse(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        blocks.forEachIndexed { i, b ->
            key(i) { Block(b, style, streaming, caret = streaming && i == blocks.lastIndex, depth = 0) }
        }
    }
}

/** Blocks already parsed, drawn as [MarkdownView] draws them. */
@Composable
fun MarkdownBlocks(blocks: List<MdBlock>, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { blocks.forEach { Block(it, style, streaming = false, caret = false, depth = 0) } }
}

@Composable
private fun Block(b: MdBlock, style: TextStyle, streaming: Boolean, caret: Boolean, depth: Int) {
    val colors = MaterialTheme.colorScheme
    when (b) {
        is MdParagraph -> InlineText(b.text, style, streaming, caret)
        is MdHeading -> {
            val t = MaterialTheme.typography
            val hs = when (b.level) {
                1 -> t.headlineSmall.copy(fontWeight = FontWeight.SemiBold)
                2 -> t.titleLarge
                3 -> t.titleMedium.copy(fontSize = style.fontSize * 1.05f)
                else -> t.titleSmall.copy(fontSize = style.fontSize)
            }
            InlineText(b.text, hs, streaming, caret, Modifier.padding(top = if (b.level <= 2) 6.dp else 2.dp))
        }
        is MdCode -> CodeBlock(b, caret)
        is MdRule -> HorizontalDivider(Modifier.padding(vertical = 6.dp), color = colors.outlineVariant)
        is MdQuote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(colors.outlineVariant, RoundedCornerShape(2.dp)))
            Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                b.blocks.forEachIndexed { i, inner ->
                    Block(inner, style.copy(color = colors.onSurfaceVariant), streaming, caret && i == b.blocks.lastIndex, depth)
                }
            }
        }
        is MdList -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            b.items.forEachIndexed { n, item ->
                Row {
                    val mark = if (b.ordered) "${b.start + n}." else when (depth % 3) { 0 -> "•"; 1 -> "◦"; else -> "▪" }
                    Text(
                        mark, style = style.copy(color = if (b.ordered) colors.onSurface else colors.onSurfaceVariant),
                        textAlign = TextAlign.End, modifier = Modifier.width(if (b.ordered) 26.dp else 18.dp).padding(end = 6.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.forEachIndexed { j, inner ->
                            Block(inner, style, streaming, caret && n == b.items.lastIndex && j == item.lastIndex, depth + 1)
                        }
                    }
                }
            }
        }
        is MdTable -> {
            val actions = LocalBlockActions.current
            if (actions == null || streaming) Table(b, style) else Column {
                Table(b, style)
                TextButton(onClick = { actions.onTable(b) }, modifier = Modifier.height(32.dp).testTag("table-to-file")) {
                    Icon(Icons.Outlined.TableChart, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Make it an Excel file", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun InlineText(text: String, style: TextStyle, streaming: Boolean, caret: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val codeBg = colors.surfaceContainerHigh
    val linkColor = colors.primary
    val caretColor = colors.onSurfaceVariant
    val annotated = remember(text, streaming, caret, codeBg, linkColor) {
        inlineAnnotated(MarkdownInline.parse(text, streaming), codeBg, linkColor, if (caret) caretColor else null)
    }
    Text(annotated, style = style, modifier = modifier)
}

/** Inline spans as styled text; links open with the platform's handler. */
fun inlineAnnotated(spans: List<MdSpan>, codeBackground: Color, linkColor: Color, caret: Color? = null): AnnotatedString = buildAnnotatedString {
    for (s in spans) {
        val st = SpanStyle(
            fontWeight = if (s.bold) FontWeight.SemiBold else null,
            fontStyle = if (s.italic) FontStyle.Italic else null,
            textDecoration = if (s.strike) TextDecoration.LineThrough else null,
            fontFamily = if (s.code) FontFamily.Monospace else null,
            background = if (s.code) codeBackground else Color.Unspecified,
            fontSize = if (s.code) 0.9.em else androidx.compose.ui.unit.TextUnit.Unspecified,
        )
        if (s.link != null) {
            withLink(LinkAnnotation.Url(s.link, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) {
                withStyle(st) { append(s.text) }
            }
        } else {
            withStyle(st) { append(if (s.code) " ${s.text} " else s.text) }
        }
    }
    if (caret != null) withStyle(SpanStyle(color = caret)) { append(" $CARET") }
}

@Composable
private fun CodeBlock(b: MdCode, caret: Boolean) {
    val colors = MaterialTheme.colorScheme
    val copy = rememberClipboard()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
    Surface(
        color = colors.surfaceContainerLow, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("code-block"),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(start = 14.dp, end = 4.dp).height(36.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(b.language.ifBlank { "code" }, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                val actions = LocalBlockActions.current
                if (actions != null && b.closed && b.code.isNotBlank()) {
                    val runs = remember(b) { actions.runs(b.language, b.code) }
                    TextButton(onClick = { actions.onCode(b.language, b.code) }, modifier = Modifier.height(32.dp).testTag("code-to-file")) {
                        Icon(if (runs) Icons.Outlined.PlayArrow else Icons.Outlined.SaveAlt, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (runs) "Preview" else "Save", style = MaterialTheme.typography.labelMedium)
                    }
                }
                TextButton(onClick = { copy(b.code); copied = true }, modifier = Modifier.height(32.dp)) {
                    Icon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (copied) "Copied" else "Copy", style = MaterialTheme.typography.labelMedium)
                }
            }
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Text(
                    if (caret) b.code + CARET else b.code, style = CodeStyle.copy(color = colors.onSurface),
                    softWrap = false, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun Table(t: MdTable, style: TextStyle) {
    val colors = MaterialTheme.colorScheme
    val cols = t.header.size
    // a column as wide as its longest cell, within reason
    val widths = remember(t) {
        (0 until cols).map { c ->
            val longest = (listOf(t.header) + t.rows).maxOf { r -> MarkdownInline.plain(r.getOrElse(c) { "" }).length }
            (longest * 8 + 28).coerceIn(72, 300)
        }
    }
    val cellStyle = style.copy(fontSize = style.fontSize * 0.93f, lineHeight = style.lineHeight * 0.9f)
    Surface(
        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, colors.outlineVariant), color = Color.Transparent,
        modifier = Modifier.widthIn(max = 2000.dp).testTag("md-table"),
    ) {
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Column {
                Row(Modifier.background(colors.surfaceContainer)) {
                    t.header.forEachIndexed { c, h -> Cell(h, widths[c], t.align[c], cellStyle.copy(fontWeight = FontWeight.SemiBold)) }
                }
                t.rows.forEach { r ->
                    HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.width((widths.sum()).dp))
                    Row { r.forEachIndexed { c, v -> Cell(v, widths[c], t.align[c], cellStyle) } }
                }
            }
        }
    }
}

@Composable
private fun Cell(text: String, width: Int, align: MdAlign, style: TextStyle) {
    val colors = MaterialTheme.colorScheme
    val annotated = remember(text) { inlineAnnotated(MarkdownInline.parse(text), colors.surfaceContainerHigh, colors.primary) }
    Text(
        annotated, style = style,
        textAlign = when (align) { MdAlign.Start -> TextAlign.Start; MdAlign.Center -> TextAlign.Center; MdAlign.End -> TextAlign.End },
        modifier = Modifier.width(width.dp).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
