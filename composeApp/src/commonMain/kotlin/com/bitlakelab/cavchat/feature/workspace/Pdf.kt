package com.bitlakelab.cavchat.feature.workspace

import com.bitlakelab.cavchat.ui.markdown.MarkdownInline
import com.bitlakelab.cavchat.ui.markdown.MarkdownParser
import com.bitlakelab.cavchat.ui.markdown.MdAlign
import com.bitlakelab.cavchat.ui.markdown.MdBlock
import com.bitlakelab.cavchat.ui.markdown.MdCode
import com.bitlakelab.cavchat.ui.markdown.MdHeading
import com.bitlakelab.cavchat.ui.markdown.MdList
import com.bitlakelab.cavchat.ui.markdown.MdParagraph
import com.bitlakelab.cavchat.ui.markdown.MdQuote
import com.bitlakelab.cavchat.ui.markdown.MdRule
import com.bitlakelab.cavchat.ui.markdown.MdSpan
import com.bitlakelab.cavchat.ui.markdown.MdTable

/**
 * An A4 .pdf from Markdown, in the fonts every reader has (Helvetica, Courier): nothing to embed,
 * but only Western European letters. [unsupported] says whether [write] would lose any text.
 */
class Pdf private constructor() {
    private class Word(val text: ByteArray, val font: Int, val width: Double, val link: String?, val spaceBefore: Boolean, val strike: Boolean)

    private val pages = mutableListOf<StringBuilder>()
    private val annotations = mutableListOf<MutableList<String>>()
    private var y = 0.0
    private val page get() = pages.last()

    private fun newPage() {
        pages += StringBuilder()
        annotations += mutableListOf<String>()
        y = HEIGHT - MARGIN
    }

    private fun room(h: Double) { if (y - h < MARGIN && y < HEIGHT - MARGIN) newPage() }

    private fun build(markdown: String): ByteArray {
        newPage()
        MarkdownParser.parse(markdown).forEach { block(it, MARGIN, 0) }
        return file()
    }

    private fun block(b: MdBlock, left: Double, depth: Int, color: String = INK) {
        when (b) {
            is MdHeading -> {
                val size = doubleArrayOf(20.0, 16.0, 13.5, 12.0, 11.0, 11.0)[b.level.coerceIn(1, 6) - 1]
                if (y < HEIGHT - MARGIN) y -= size * 0.6
                room(size * 1.3 + 30) // never the last line of a page
                text(b.text, left, size, INK, bold = true)
                y -= size * 0.35
            }
            is MdParagraph -> { text(b.text, left, SIZE, color); y -= 7 }
            is MdCode -> code(b.code, left)
            MdRule -> { room(14.0); y -= 6; line(left, y, WIDTH - MARGIN, y); y -= 10 }
            is MdQuote -> b.blocks.forEach { inner ->
                val from = y
                val on = pages.size
                block(inner, left + 14, depth, GREY)
                if (on == pages.size) page.append("0.75 0.77 0.82 RG 2 w ${n(left + 3)} ${n(from - 2)} m ${n(left + 3)} ${n(y + 6)} l S\n")
            }
            is MdList -> {
                b.items.forEachIndexed { i, item ->
                    val mark = if (b.ordered) "${b.start + i}." else if (depth % 2 == 0) "\u2022" else "\u2013"
                    room(SIZE * LEADING)
                    val at = y
                    val on = pages.size
                    val w = width(encode(mark), REGULAR, SIZE)
                    // the mark on the item's first line, which the same room() put on this page
                    show(encode(mark), left + 14 - w, at - SIZE, REGULAR, SIZE, color)
                    item.forEach { inner ->
                        if (inner is MdParagraph) { text(inner.text, left + 20, SIZE, color); y -= 3 } else block(inner, left + 20, depth + 1, color)
                    }
                    if (item.isEmpty() && on == pages.size) y -= SIZE * LEADING
                }
                if (depth == 0) y -= 5
            }
            is MdTable -> table(b, left)
        }
    }

    private fun words(text: String, bold: Boolean, size: Double): List<Word?> {
        val out = mutableListOf<Word?>() // null: a line break
        for (s: MdSpan in MarkdownInline.parse(text)) {
            val font = if (s.code) MONO else if (s.bold || bold) (if (s.italic) BOLD_ITALIC else BOLD) else if (s.italic) ITALIC else REGULAR
            s.text.split('\n').forEachIndexed { i, l ->
                if (i > 0) out += null
                val parts = l.split(' ')
                parts.forEachIndexed { k, w ->
                    if (w.isNotEmpty()) encode(w).let { e -> out += Word(e, font, width(e, font, size), s.link, k > 0, s.strike) }
                    else if (k > 0) out += Word(ByteArray(0), font, 0.0, null, true, false)
                }
            }
        }
        return out
    }

    /** Words in lines no wider than [max]; a word wider than that is cut. */
    private fun wrap(words: List<Word?>, max: Double, size: Double): List<List<Word>> {
        val lines = mutableListOf(mutableListOf<Word>())
        var x = 0.0
        val space = 0.278 * size
        for (w in words) {
            if (w == null) { lines += mutableListOf<Word>(); x = 0.0; continue }
            val gap = if (w.spaceBefore && lines.last().isNotEmpty()) space else 0.0
            if (x + gap + w.width > max && lines.last().isNotEmpty() && w.text.isNotEmpty()) { lines += mutableListOf<Word>(); x = 0.0 }
            if (w.width > max) {
                var from = 0
                while (from < w.text.size) {
                    var to = from + 1
                    while (to < w.text.size && width(w.text.copyOfRange(from, to + 1), w.font, size) <= max) to++
                    val piece = w.text.copyOfRange(from, to)
                    if (from > 0) lines += mutableListOf<Word>()
                    x = width(piece, w.font, size)
                    lines.last() += Word(piece, w.font, x, w.link, false, w.strike)
                    from = to
                }
                continue
            }
            x += (if (lines.last().isEmpty()) 0.0 else gap) + w.width
            lines.last() += w
        }
        return lines
    }

    private fun draw(line: List<Word>, left: Double, base: Double, size: Double, color: String) {
        var x = left
        line.forEachIndexed { i, w ->
            if (i > 0 && w.spaceBefore) x += 0.278 * size
            if (w.text.isNotEmpty()) {
                show(w.text, x, base, w.font, size, if (w.link != null) "0.1 0.34 0.77" else color)
                if (w.strike) line(x, base + size * 0.3, x + w.width, base + size * 0.3)
                if (w.link != null && (w.link.startsWith("http") || w.link.startsWith("mailto:"))) {
                    annotations.last() += "<</Type/Annot/Subtype/Link/Rect[${n(x)} ${n(base - 2)} ${n(x + w.width)} ${n(base + size)}]/Border[0 0 0]/A<</S/URI/URI${literal(w.link.encodeToByteArray())}>>>>"
                }
            }
            x += w.width
        }
    }

    private fun text(text: String, left: Double, size: Double, color: String, bold: Boolean = false) {
        for (l in wrap(words(text, bold, size), WIDTH - MARGIN - left, size)) {
            room(size * LEADING)
            draw(l, left, y - size, size, color)
            y -= size * LEADING
        }
    }

    private fun code(code: String, left: Double) {
        val size = 9.0
        val per = ((WIDTH - MARGIN - left - 16) / (0.6 * size)).toInt().coerceAtLeast(10)
        val lines = code.split('\n').flatMap { l -> encode(l.replace("\t", "    ")).let { b -> if (b.isEmpty()) listOf(b) else b.toList().chunked(per).map { it.toByteArray() } } }
        for (l in lines) {
            val h = size * 1.35
            room(h)
            page.append("0.95 0.96 0.98 rg ${n(left)} ${n(y - h)} ${n(WIDTH - MARGIN - left)} ${n(h + 0.3)} re f\n")
            show(l, left + 8, y - size, MONO, size, INK)
            y -= h
        }
        y -= 10
    }

    private fun table(t: MdTable, left: Double) {
        val cols = t.header.size.coerceAtLeast(1)
        val rows = listOf(t.header) + t.rows
        val size = 9.5
        val total = WIDTH - MARGIN - left
        // columns share the width by their longest text, none narrower than a readable word
        val wants = (0 until cols).map { c -> rows.maxOf { width(encode(MarkdownInline.plain(it.getOrElse(c) { "" })), BOLD, size) }.coerceIn(24.0, 260.0) + 14 }
        val scale = (total / wants.sum()).coerceAtMost(1.0)
        val widths = wants.map { it * scale }
        rows.forEachIndexed { r, row ->
            val cells = (0 until cols).map { c -> wrap(words(row.getOrElse(c) { "" }, r == 0, size), widths[c] - 12, size) }
            val h = cells.maxOf { it.size } * size * LEADING + 8
            room(h)
            if (r == 0) page.append("0.91 0.93 0.96 rg ${n(left)} ${n(y - h)} ${n(widths.sum())} ${n(h)} re f\n")
            var x = left
            cells.forEachIndexed { c, lines ->
                lines.forEachIndexed { i, l ->
                    val w = l.withIndex().sumOf { (k, v) -> v.width + if (k > 0 && v.spaceBefore) 0.278 * size else 0.0 }
                    val free = (widths[c] - 12 - w).coerceAtLeast(0.0)
                    val shift = when (t.align.getOrNull(c)) { MdAlign.End -> free; MdAlign.Center -> free / 2; else -> 0.0 }
                    draw(l, x + 6 + shift, y - 4 - size - i * size * LEADING, size, INK)
                }
                x += widths[c]
            }
            line(left, y - h, left + widths.sum(), y - h)
            y -= h
        }
        y -= 12
    }

    private fun line(x1: Double, y1: Double, x2: Double, y2: Double) {
        page.append("0.75 0.77 0.82 RG 0.6 w ${n(x1)} ${n(y1)} m ${n(x2)} ${n(y2)} l S\n")
    }

    private fun show(text: ByteArray, x: Double, base: Double, font: Int, size: Double, color: String) {
        page.append("BT $color rg /F$font ${n(size)} Tf ${n(x)} ${n(base)} Td ${literal(text)} Tj ET\n")
    }

    /** A PDF string of [b], in ASCII: what is not plain goes as octal. */
    private fun literal(b: ByteArray): String = buildString {
        append('(')
        for (x in b) {
            val c = x.toInt() and 0xff
            when {
                c == '('.code || c == ')'.code || c == '\\'.code -> append('\\').append(c.toChar())
                c in 32..126 -> append(c.toChar())
                else -> append('\\').append(c.toString(8).padStart(3, '0'))
            }
        }
        append(')')
    }

    private fun file(): ByteArray {
        val out = ByteSink()
        val offsets = mutableListOf<Int>()
        fun obj(body: String) {
            offsets += out.size
            out.ascii("${offsets.size} 0 obj\n$body\nendobj\n")
        }
        out.ascii("%PDF-1.4\n")
        val first = 3 + FONTS.size
        obj("<</Type/Catalog/Pages 2 0 R>>")
        obj("<</Type/Pages/Count ${pages.size}/Kids[${pages.indices.joinToString(" ") { "${first + it * 2} 0 R" }}]>>")
        FONTS.forEach { obj("<</Type/Font/Subtype/Type1/BaseFont/$it/Encoding/WinAnsiEncoding>>") }
        val fonts = FONTS.indices.joinToString("") { "/F$it ${3 + it} 0 R" }
        pages.forEachIndexed { i, p ->
            obj("<</Type/Page/Parent 2 0 R/MediaBox[0 0 ${n(WIDTH)} ${n(HEIGHT)}]/Resources<</Font<<$fonts>>>>/Contents ${first + i * 2 + 1} 0 R/Annots[${annotations[i].joinToString("")}]>>")
            obj("<</Length ${p.length}>>\nstream\n${p}endstream")
        }
        val xref = out.size
        out.ascii("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { out.ascii(it.toString().padStart(10, '0') + " 00000 n \n") }
        out.ascii("trailer\n<</Size ${offsets.size + 1}/Root 1 0 R>>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }

    companion object {
        fun write(markdown: String): ByteArray = Pdf().build(markdown)

        /** The letters of [markdown] these fonts do not have (another alphabet); marks and emoji are only left out. */
        fun unsupported(markdown: String): Boolean = markdown.any { it.isLetter() && !it.isSurrogate() && code(it) == null }

        private const val WIDTH = 595.28
        private const val HEIGHT = 841.89
        private const val MARGIN = 56.0
        private const val SIZE = 10.5
        private const val LEADING = 1.42
        private const val INK = "0.1 0.12 0.18"
        private const val GREY = "0.36 0.4 0.48"
        private const val REGULAR = 0
        private const val BOLD = 1
        private const val ITALIC = 2
        private const val BOLD_ITALIC = 3
        private const val MONO = 4
        private val FONTS = listOf("Helvetica", "Helvetica-Bold", "Helvetica-Oblique", "Helvetica-BoldOblique", "Courier")

        /** Two decimals, never an exponent. */
        private fun n(v: Double): String {
            val c = kotlin.math.round(v * 100).toLong()
            val a = kotlin.math.abs(c)
            return (if (c < 0) "-" else "") + (a / 100) + "." + (a % 100).toString().padStart(2, '0')
        }

        /** Windows-1252's 0x80–0x9F. */
        private const val HIGH = "€\u0000‚ƒ„…†‡ˆ‰Š‹Œ\u0000Ž\u0000\u0000‘’“”•–—˜™š›œ\u0000žŸ"

        private fun code(c: Char): Int? = when {
            c.code in 32..126 || c.code in 0xA0..0xFF -> c.code
            c == '\u0000' -> null
            else -> HIGH.indexOf(c).takeIf { it >= 0 }?.let { 0x80 + it }
        }

        private val alike = mapOf('→' to "->", '←' to "<-", '⇒' to "=>", '≤' to "<=", '≥' to ">=", '≠' to "!=", '−' to "-", '✓' to "x", '✔' to "x", '\u2011' to "-", '\u202F' to " ", '\u2009' to " ", '≈' to "~", '●' to "\u2022", '▪' to "\u2022", '◦' to "-")

        private fun encode(s: String): ByteArray = s.flatMap { c ->
            code(c)?.let { listOf(it.toByte()) }
                ?: alike[c]?.map { code(it)!!.toByte() }
                ?: if (c.isLetter() && !c.isSurrogate()) listOf('?'.code.toByte()) else emptyList()
        }.toByteArray()

        // Adobe's metrics of the characters 32–126, in thousandths of the size
        private val HELVETICA = intArrayOf(
            278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
            1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
            333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584,
        )
        private val HELVETICA_BOLD = intArrayOf(
            278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
            975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
            333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611, 611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584,
        )
        /** The plain letter whose width each of 0xC0–0xFF has; a space stands for the ones given below. */
        private const val BASES = "AAAAAA CEEEEIIIIDNOOOOO*OUUUUYPBaaaaaa ceeeeiiiionooooo*ouuuuyby"

        private fun width(b: ByteArray, font: Int, size: Double): Double {
            if (font == MONO) return b.size * 0.6 * size
            val t = if (font == BOLD || font == BOLD_ITALIC) HELVETICA_BOLD else HELVETICA
            var w = 0
            for (x in b) {
                val c = x.toInt() and 0xff
                w += when {
                    c in 32..126 -> t[c - 32]
                    c == 0xC6 || c == 0x8C || c == 0x97 || c == 0x99 || c == 0x85 -> 1000
                    c == 0xE6 || c == 0x9C -> 889
                    c in 0xEC..0xEF -> 278
                    c == 0xD7 || c == 0xF7 -> 584
                    c >= 0xC0 -> t[BASES[c - 0xC0].code - 32]
                    c == 0x95 -> 350
                    c == 0x91 || c == 0x92 -> t['\''.code - 32] + 31
                    c == 0x93 || c == 0x94 -> if (t === HELVETICA) 333 else 500
                    c == 0xA0 -> 278
                    c == 0xAA || c == 0xBA || c == 0xB0 -> 385
                    c == 0xA1 || c == 0xB7 -> 333
                    else -> 580
                }
            }
            return w * size / 1000
        }
    }
}
