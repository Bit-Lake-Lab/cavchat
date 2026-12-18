package com.bitlakelab.iagallery.ui.markdown

import androidx.compose.runtime.Immutable

/** A block of Markdown: what a chat answer is made of. Inline text stays raw until it is drawn. */
@Immutable
sealed interface MdBlock

@Immutable
data class MdHeading(val level: Int, val text: String) : MdBlock

@Immutable
data class MdParagraph(val text: String) : MdBlock

/** A fenced code block; [closed] is false while an answer is still streaming it. */
@Immutable
data class MdCode(val language: String, val code: String, val closed: Boolean = true) : MdBlock

@Immutable
data class MdQuote(val blocks: List<MdBlock>) : MdBlock

@Immutable
data class MdList(val ordered: Boolean, val start: Int, val items: List<List<MdBlock>>) : MdBlock

enum class MdAlign { Start, Center, End }

@Immutable
data class MdTable(val header: List<String>, val align: List<MdAlign>, val rows: List<List<String>>) : MdBlock

@Immutable
data object MdRule : MdBlock

/**
 * The Markdown chat models write (CommonMark's blocks plus GitHub's tables, fences and strikethrough),
 * parsed in one pass over the lines. It tolerates text cut anywhere, as a streaming answer is: an
 * open fence is a code block so far, a table without its separator row is still a paragraph.
 * Line breaks inside a paragraph are kept (models write poems and addresses that way).
 */
object MarkdownParser {
    fun parse(source: String): List<MdBlock> = blocks(source.replace("\r\n", "\n").replace('\t', ' ').split('\n'))

    private val heading = Regex("^(#{1,6})(?:\\s+(.*?))?\\s*#*\\s*$")
    private val rule = Regex("^(?:(?:\\*\\s*){3,}|(?:-\\s*){3,}|(?:_\\s*){3,})$")
    private val bullet = Regex("^([*+-])(\\s+)(.*)$")
    private val ordered = Regex("^(\\d{1,9})([.)])(\\s+)(.*)$")
    private val emptyBullet = Regex("^([*+-]|\\d{1,9}[.)])$")
    private val tableSeparator = Regex("^\\|?\\s*:?-{1,}:?\\s*(\\|\\s*:?-{1,}:?\\s*)*\\|?$")

    private class Item(val ordered: Boolean, val number: Int, val marker: Char, val contentIndent: Int, val first: String)

    private fun item(line: String): Item? {
        val t = line.trimStart()
        val indent = line.length - t.length
        bullet.find(t)?.let { m ->
            if (rule.matches(t)) return null
            val (mark, space, rest) = m.destructured
            return Item(false, 0, mark[0], indent + 1 + space.length.coerceAtMost(4), rest)
        }
        ordered.find(t)?.let { m ->
            val (num, delim, space, rest) = m.destructured
            return Item(true, num.toIntOrNull() ?: 1, delim[0], indent + num.length + 1 + space.length.coerceAtMost(4), rest)
        }
        if (emptyBullet.matches(t)) {
            val ord = t[0].isDigit()
            return Item(ord, if (ord) t.dropLast(1).toIntOrNull() ?: 1 else 0, t.last(), indent + t.length + 1, "")
        }
        return null
    }

    private fun fence(t: String): Pair<String, String>? {
        val ch = t.firstOrNull() ?: return null
        if (ch != '`' && ch != '~') return null
        val run = t.takeWhile { it == ch }
        if (run.length < 3) return null
        val info = t.drop(run.length).trim()
        if (ch == '`' && '`' in info) return null
        return run to info.substringBefore(' ')
    }

    private fun isTableRow(line: String) = line.contains('|')

    fun splitRow(line: String): List<String> {
        var t = line.trim()
        if (t.startsWith("|")) t = t.drop(1)
        if (t.endsWith("|") && !t.endsWith("\\|")) t = t.dropLast(1)
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        var inCode = false
        while (i < t.length) {
            val c = t[i]
            when {
                c == '\\' && i + 1 < t.length && t[i + 1] == '|' -> { cur.append('|'); i++ }
                c == '`' -> { inCode = !inCode; cur.append(c) }
                c == '|' && !inCode -> { cells += cur.toString().trim(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        cells += cur.toString().trim()
        return cells
    }

    private fun startsBlock(t: String): Boolean =
        t.startsWith(">") || fence(t) != null || heading.matches(t) || rule.matches(t)

    private fun blocks(lines: List<String>): List<MdBlock> {
        val out = mutableListOf<MdBlock>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += MdParagraph(para.toString().trimEnd())
            para.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            val indent = line.length - line.trimStart().length
            if (t.isEmpty()) { flush(); i++; continue }
            // indented code (4 spaces) only outside a paragraph, as in CommonMark
            if (indent >= 4 && para.isEmpty()) {
                val code = mutableListOf<String>()
                while (i < lines.size && (lines[i].isBlank() || lines[i].length - lines[i].trimStart().length >= 4)) {
                    code += lines[i].drop(4.coerceAtMost(lines[i].length)); i++
                }
                out += MdCode("", code.joinToString("\n").trimEnd('\n'))
                continue
            }
            val f = fence(t)
            if (f != null) {
                flush()
                val (marker, lang) = f
                val code = mutableListOf<String>()
                i++
                var closed = false
                while (i < lines.size) {
                    val l = lines[i]
                    val lt = l.trim()
                    if (lt.startsWith(marker) && lt.all { it == marker[0] }) { closed = true; i++; break }
                    code += if (indent > 0) l.drop(indent.coerceAtMost(l.length - l.trimStart().length)) else l
                    i++
                }
                out += MdCode(lang, code.joinToString("\n"), closed)
                continue
            }
            heading.find(t)?.let { m ->
                flush()
                out += MdHeading(m.groupValues[1].length, m.groupValues[2].trim())
                i++
            }?.let { continue }
            // a paragraph underlined with === or --- is a heading
            if (para.isNotEmpty() && (t.all { it == '=' } || (t.all { it == '-' } && t.length >= 2))) {
                val text = para.toString().trim()
                para.clear()
                out += MdHeading(if (t[0] == '=') 1 else 2, text.replace('\n', ' '))
                i++
                continue
            }
            if (rule.matches(t)) { flush(); out += MdRule; i++; continue }
            if (t.startsWith(">")) {
                flush()
                val inner = mutableListOf<String>()
                while (i < lines.size) {
                    val lt = lines[i].trim()
                    if (lt.startsWith(">")) inner += lt.drop(1).let { if (it.startsWith(" ")) it.drop(1) else it }
                    else if (lt.isNotEmpty() && inner.isNotEmpty() && !startsBlock(lt) && item(lines[i]) == null) inner += lt // lazy continuation
                    else break
                    i++
                }
                out += MdQuote(blocks(inner))
                continue
            }
            val first = item(line)
            if (first != null && (para.isEmpty() || first.first.isNotEmpty())) {
                flush()
                i = list(lines, i, first, indent, out)
                continue
            }
            if (isTableRow(t) && i + 1 < lines.size && tableSeparator.matches(lines[i + 1].trim()) && lines[i + 1].contains('-')) {
                flush()
                val header = splitRow(t)
                val align = splitRow(lines[i + 1].trim()).map { c ->
                    when {
                        c.startsWith(":") && c.endsWith(":") -> MdAlign.Center
                        c.endsWith(":") -> MdAlign.End
                        else -> MdAlign.Start
                    }
                }
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].isNotBlank() && isTableRow(lines[i])) {
                    val cells = splitRow(lines[i])
                    rows += List(header.size) { c -> cells.getOrElse(c) { "" } }
                    i++
                }
                out += MdTable(header, List(header.size) { c -> align.getOrElse(c) { MdAlign.Start } }, rows)
                continue
            }
            if (para.isNotEmpty()) para.append('\n')
            para.append(t)
            i++
        }
        flush()
        return out
    }

    /** Parses the list starting at [start]; returns the index of the first line after it. */
    private fun list(lines: List<String>, start: Int, first: Item, baseIndent: Int, out: MutableList<MdBlock>): Int {
        val items = mutableListOf<List<MdBlock>>()
        var current = mutableListOf(first.first)
        var contentIndent = first.contentIndent
        var i = start + 1
        var blank = false
        fun finish() { items += blocks(current) }
        while (i < lines.size) {
            val l = lines[i]
            if (l.isBlank()) { blank = true; current += ""; i++; continue }
            val ind = l.length - l.trimStart().length
            val next = item(l)
            if (next != null && ind <= baseIndent + 1 && ind < contentIndent) {
                if (next.ordered != first.ordered || (!next.ordered && next.marker != first.marker)) break
                finish()
                current = mutableListOf(next.first)
                contentIndent = next.contentIndent
                blank = false
                i++
                continue
            }
            if (ind > baseIndent && (ind >= contentIndent || next != null || !blank)) {
                current += l.drop(minOf(ind, contentIndent))
                blank = false
                i++
                continue
            }
            // lazy continuation of the item's paragraph
            if (!blank && ind <= baseIndent && next == null && !startsBlock(l.trim())) {
                current += l.trim()
                i++
                continue
            }
            break
        }
        finish()
        // blank lines that ended the list belong to no item
        out += MdList(first.ordered, first.number, items)
        return i
    }
}

/** A run of inline text with its styles. */
@Immutable
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
)

/**
 * Inline Markdown: `code`, **bold**, *italic*, ***both***, ~~strike~~, [links](url), <autolinks>,
 * bare URLs and backslash escapes. With [streaming], a marker opened and not yet closed styles the
 * rest of the text instead of showing as a stray asterisk.
 */
object MarkdownInline {
    fun parse(text: String, streaming: Boolean = false): List<MdSpan> {
        val out = mutableListOf<MdSpan>()
        Parser(text, streaming, out).run(0, text.length, Style())
        return merge(out)
    }

    /** The text without its markers. */
    fun plain(text: String): String = parse(text).joinToString("") { it.text }

    private data class Style(val bold: Boolean = false, val italic: Boolean = false, val strike: Boolean = false, val link: String? = null)

    private fun merge(spans: List<MdSpan>): List<MdSpan> {
        val r = mutableListOf<MdSpan>()
        for (s in spans) {
            if (s.text.isEmpty()) continue
            val last = r.lastOrNull()
            if (last != null && last.copy(text = "") == s.copy(text = "")) r[r.lastIndex] = last.copy(text = last.text + s.text) else r += s
        }
        return r
    }

    private class Parser(val s: String, val streaming: Boolean, val out: MutableList<MdSpan>) {
        fun emit(text: String, st: Style, code: Boolean = false) {
            out += MdSpan(text, st.bold, st.italic, st.strike, code, st.link)
        }

        fun run(from: Int, to: Int, st: Style) {
            val buf = StringBuilder()
            fun flush() { if (buf.isNotEmpty()) { emit(buf.toString(), st); buf.clear() } }
            var i = from
            while (i < to) {
                val c = s[i]
                // escapes
                if (c == '\\' && i + 1 < to && s[i + 1] in ESCAPABLE) { buf.append(s[i + 1]); i += 2; continue }
                // code spans
                if (c == '`') {
                    val run = countRun(i, to, '`')
                    val close = findRun(i + run, to, '`', run)
                    if (close >= 0) {
                        flush()
                        var code = s.substring(i + run, close)
                        if (code.length >= 2 && code.startsWith(" ") && code.endsWith(" ") && code.isNotBlank()) code = code.substring(1, code.length - 1)
                        emit(code, st, code = true)
                        i = close + run
                        continue
                    }
                    if (streaming) { flush(); emit(s.substring(i + run, to), st, code = true); return }
                    buf.append(s, i, i + run); i += run; continue
                }
                // links [text](url)
                if (c == '[' && st.link == null) {
                    val closeText = matching(i, to, '[', ']')
                    if (closeText > 0 && closeText + 1 < to && s[closeText + 1] == '(') {
                        val closeUrl = s.indexOf(')', closeText + 2).takeIf { it in 0 until to }
                        if (closeUrl != null) {
                            val url = s.substring(closeText + 2, closeUrl).trim().substringBefore(' ').removePrefix("<").removeSuffix(">")
                            if (url.isNotEmpty() && ' ' !in url) {
                                flush()
                                run(i + 1, closeText, st.copy(link = url))
                                i = closeUrl + 1
                                continue
                            }
                        }
                    }
                }
                // autolinks <https://…> and bare URLs
                if (c == '<' && st.link == null) {
                    val close = s.indexOf('>', i + 1).takeIf { it in 0 until to }
                    val inner = close?.let { s.substring(i + 1, it) }
                    if (inner != null && (inner.startsWith("http://") || inner.startsWith("https://")) && ' ' !in inner) {
                        flush(); emit(inner, st.copy(link = inner)); i = close + 1; continue
                    }
                }
                if ((c == 'h') && st.link == null && (s.startsWith("https://", i) || s.startsWith("http://", i)) && (i == from || !s[i - 1].isLetterOrDigit())) {
                    var end = i
                    while (end < to && !s[end].isWhitespace() && s[end] != '<' && s[end] != '>') end++
                    while (end > i && s[end - 1] in ".,;:!?)'\"*_") end--
                    val url = s.substring(i, end)
                    if (url.length > 8) { flush(); emit(url, st.copy(link = url)); i = end; continue }
                }
                // strikethrough
                if (c == '~' && i + 1 < to && s[i + 1] == '~') {
                    val close = findDelimiter(i + 2, to, "~~")
                    if (close >= 0 && i + 2 < close) { flush(); run(i + 2, close, st.copy(strike = true)); i = close + 2; continue }
                    if (close < 0 && streaming && i + 2 < to) { flush(); run(i + 2, to, st.copy(strike = true)); return }
                }
                // emphasis
                if (c == '*' || c == '_') {
                    val run = countRun(i, to, c)
                    val openOk = i + run < to && !s[i + run].isWhitespace() &&
                        (c == '*' || i == from || !s[i - 1].isLetterOrDigit())
                    if (openOk && run >= 2) {
                        val marker = "$c$c"
                        val close = findClosing(i + 2, to, marker, c)
                        if (close >= 0) { flush(); run(i + 2, close, st.copy(bold = true)); i = close + 2; continue }
                        if (streaming) { flush(); run(i + 2, to, st.copy(bold = true)); return }
                    } else if (openOk && run == 1) {
                        val close = findClosing(i + 1, to, "$c", c)
                        if (close >= 0) { flush(); run(i + 1, close, st.copy(italic = true)); i = close + 1; continue }
                        if (streaming && c == '*') { flush(); run(i + 1, to, st.copy(italic = true)); return }
                    }
                    buf.append(s, i, i + run); i += run; continue
                }
                buf.append(c)
                i++
            }
            flush()
        }

        fun countRun(i: Int, to: Int, c: Char): Int {
            var n = 0
            while (i + n < to && s[i + n] == c) n++
            return n
        }

        fun findRun(from: Int, to: Int, c: Char, len: Int): Int {
            var i = from
            while (i < to) {
                if (s[i] == c) {
                    val n = countRun(i, to, c)
                    if (n == len) return i
                    i += n
                } else i++
            }
            return -1
        }

        fun matching(open: Int, to: Int, o: Char, cl: Char): Int {
            var depth = 0
            var i = open
            while (i < to) {
                when (s[i]) {
                    '\\' -> i++
                    o -> depth++
                    cl -> { depth--; if (depth == 0) return i }
                }
                i++
            }
            return -1
        }

        fun findDelimiter(from: Int, to: Int, d: String): Int {
            var i = from
            while (i <= to - d.length) {
                if (s[i] == '\\') { i += 2; continue }
                if (s[i] == '`') { val r = countRun(i, to, '`'); val cl = findRun(i + r, to, '`', r); i = if (cl >= 0) cl + r else i + r; continue }
                if (s.startsWith(d, i)) return i
                i++
            }
            return -1
        }

        /** A closing [marker]: not after a space, and for "_" not inside a word. */
        fun findClosing(from: Int, to: Int, marker: String, c: Char): Int {
            var i = from
            while (i <= to - marker.length) {
                val ch = s[i]
                if (ch == '\\') { i += 2; continue }
                if (ch == '`') { val r = countRun(i, to, '`'); val cl = findRun(i + r, to, '`', r); i = if (cl >= 0) cl + r else i + r; continue }
                if (ch == '[' ) { val m = matching(i, to, '[', ']'); if (m > 0) { i = m + 1; continue } }
                if (ch == c) {
                    val run = countRun(i, to, c)
                    val before = s[i - 1]
                    val after = s.getOrNull(i + run)
                    val closeOk = !before.isWhitespace() && i > from && (c == '*' || after == null || i + run >= to || !after.isLetterOrDigit())
                    if (closeOk) {
                        if (marker.length == 1 && run == 1) return i
                        if (marker.length == 2 && run >= 2) return i + run - 2
                        if (marker.length == 1 && run == 3) return i + 2
                        if (marker.length == 1 && run == 2) { i += run; continue }
                    }
                    i += run
                    continue
                }
                i++
            }
            return -1
        }
    }

    private const val ESCAPABLE = "\\`*_{}[]()#+-.!|~<>"
}
