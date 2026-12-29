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
import com.bitlakelab.cavchat.ui.markdown.MdTable

/** A .docx file from Markdown, with Word's own headings, lists, tables and links. */
class Docx private constructor() {
    private val body = StringBuilder()
    private val links = mutableListOf<String>()
    /** Each list is its own numbering, so an ordered one starts again: whether it is ordered, and from what. */
    private val lists = mutableListOf<Pair<Boolean, Int>>()

    private fun build(markdown: String): ByteArray {
        MarkdownParser.parse(markdown).forEach { block(it, "") }
        val zip = ZipWriter()
        zip.add(
            "[Content_Types].xml",
            Xlsx.HEAD + """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/></Types>""",
        )
        zip.add("_rels/.rels", Xlsx.HEAD + """<Relationships xmlns="${Xlsx.RELS}"><Relationship Id="rId1" Type="${Xlsx.OFFICE}/officeDocument" Target="word/document.xml"/></Relationships>""")
        zip.add(
            "word/_rels/document.xml.rels",
            Xlsx.HEAD + """<Relationships xmlns="${Xlsx.RELS}"><Relationship Id="rId1" Type="${Xlsx.OFFICE}/styles" Target="styles.xml"/><Relationship Id="rId2" Type="${Xlsx.OFFICE}/numbering" Target="numbering.xml"/>""" +
                links.mapIndexed { i, l -> """<Relationship Id="link$i" Type="${Xlsx.OFFICE}/hyperlink" Target="${xml(l)}" TargetMode="External"/>""" }.joinToString("") + "</Relationships>",
        )
        zip.add("word/styles.xml", STYLES)
        zip.add("word/numbering.xml", numbering())
        zip.add(
            "word/document.xml",
            Xlsx.HEAD + """<w:document xmlns:w="$W" xmlns:r="${Xlsx.OFFICE}"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1304" w:right="1304" w:bottom="1304" w:left="1304" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""",
        )
        return zip.finish()
    }

    private fun paragraph(text: String, props: String, run: String = "") {
        body.append("<w:p>")
        if (props.isNotEmpty()) body.append("<w:pPr>").append(props).append("</w:pPr>")
        body.append(runs(text, run)).append("</w:p>")
    }

    private fun runs(text: String, extra: String): String = MarkdownInline.parse(text).joinToString("") { s ->
        val props = buildString {
            if (s.link != null) append("<w:rStyle w:val=\"Hyperlink\"/>")
            if (s.code) append("<w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:cs=\"Courier New\"/>")
            if (s.bold || extra == BOLD) append("<w:b/>")
            if (s.italic) append("<w:i/>")
            if (s.strike) append("<w:strike/>")
        }
        val run = "<w:r>" + (if (props.isEmpty()) "" else "<w:rPr>$props</w:rPr>") + text(s.text) + "</w:r>"
        val link = s.link?.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("mailto:") }
        if (link == null) run else {
            links += link
            "<w:hyperlink r:id=\"link${links.lastIndex}\">$run</w:hyperlink>"
        }
    }

    private fun text(s: String) = s.split('\n').joinToString("<w:br/>") { "<w:t xml:space=\"preserve\">${xml(it)}</w:t>" }

    /** [indent]: the paragraph properties of the quote or list the block is in. */
    private fun block(b: MdBlock, indent: String, depth: Int = 0) {
        when (b) {
            is MdHeading -> paragraph(b.text, "<w:pStyle w:val=\"Heading${b.level.coerceAtMost(6)}\"/>")
            is MdParagraph -> paragraph(b.text, indent)
            is MdCode -> b.code.split('\n').let { lines ->
                body.append("<w:p><w:pPr><w:pStyle w:val=\"Code\"/></w:pPr><w:r>").append(text(lines.joinToString("\n"))).append("</w:r></w:p>")
            }
            MdRule -> body.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" w:color=\"BFC5D2\"/></w:pBdr></w:pPr></w:p>")
            is MdQuote -> b.blocks.forEach { block(it, "<w:pStyle w:val=\"Quote\"/>", depth) }
            is MdList -> {
                lists += b.ordered to b.start
                val id = lists.size
                val level = depth.coerceAtMost(8)
                b.items.forEach { item ->
                    item.forEachIndexed { i, inner ->
                        when {
                            inner is MdParagraph && i == 0 -> paragraph(
                                inner.text, "<w:pStyle w:val=\"ListParagraph\"/><w:numPr><w:ilvl w:val=\"$level\"/><w:numId w:val=\"$id\"/></w:numPr>",
                            )
                            inner is MdParagraph -> paragraph(inner.text, "<w:pStyle w:val=\"ListParagraph\"/><w:ind w:left=\"${(level + 1) * 720}\"/>")
                            else -> block(inner, indent, depth + 1)
                        }
                    }
                }
            }
            is MdTable -> table(b)
        }
    }

    private fun table(t: MdTable) {
        val cols = t.header.size.coerceAtLeast(1)
        val width = PAGE_WIDTH / cols
        body.append("<w:tbl><w:tblPr><w:tblW w:w=\"$PAGE_WIDTH\" w:type=\"dxa\"/><w:tblBorders>")
        for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) body.append("<w:$side w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFC5D2\"/>")
        body.append("</w:tblBorders><w:tblCellMar><w:left w:w=\"100\" w:type=\"dxa\"/><w:right w:w=\"100\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>")
        repeat(cols) { body.append("<w:gridCol w:w=\"$width\"/>") }
        body.append("</w:tblGrid>")
        (listOf(t.header) + t.rows).forEachIndexed { r, row ->
            body.append("<w:tr>")
            if (r == 0) body.append("<w:trPr><w:tblHeader/></w:trPr>")
            for (c in 0 until cols) {
                body.append("<w:tc><w:tcPr><w:tcW w:w=\"$width\" w:type=\"dxa\"/>")
                if (r == 0) body.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"E8ECF4\"/>")
                body.append("</w:tcPr>")
                val align = when (t.align.getOrNull(c)) { MdAlign.Center -> "<w:jc w:val=\"center\"/>"; MdAlign.End -> "<w:jc w:val=\"right\"/>"; else -> "" }
                paragraph(row.getOrElse(c) { "" }, "<w:spacing w:before=\"40\" w:after=\"40\"/>$align", if (r == 0) BOLD else "")
                body.append("</w:tc>")
            }
            body.append("</w:tr>")
        }
        // Word joins two tables with nothing between them, and wants a paragraph after the last
        body.append("</w:tbl><w:p/>")
    }

    private fun numbering(): String = buildString {
        append(Xlsx.HEAD).append("<w:numbering xmlns:w=\"$W\">")
        lists.forEachIndexed { i, (ordered, start) ->
            append("<w:abstractNum w:abstractNumId=\"$i\"><w:multiLevelType w:val=\"hybridMultilevel\"/>")
            for (l in 0..8) {
                val mark = when (l % 3) { 0 -> "•"; 1 -> "◦"; else -> "▪" }
                append("<w:lvl w:ilvl=\"$l\"><w:start w:val=\"$start\"/><w:numFmt w:val=\"${if (ordered) "decimal" else "bullet"}\"/>")
                append("<w:lvlText w:val=\"${if (ordered) "%${l + 1}." else mark}\"/><w:lvlJc w:val=\"left\"/><w:pPr><w:ind w:left=\"${(l + 1) * 720}\" w:hanging=\"360\"/></w:pPr></w:lvl>")
            }
            append("</w:abstractNum>")
        }
        lists.indices.forEach { append("<w:num w:numId=\"${it + 1}\"><w:abstractNumId w:val=\"$it\"/></w:num>") }
        append("</w:numbering>")
    }

    companion object {
        fun write(markdown: String): ByteArray = Docx().build(markdown)

        private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        private const val BOLD = "bold"
        private const val PAGE_WIDTH = 9298

        private val STYLES = buildString {
            append(Xlsx.HEAD).append("<w:styles xmlns:w=\"$W\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/></w:rPr></w:rPrDefault>")
            append("<w:pPrDefault><w:pPr><w:spacing w:after=\"140\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>")
            append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>")
            listOf(36, 30, 26, 24, 22, 22).forEachIndexed { i, size ->
                append("<w:style w:type=\"paragraph\" w:styleId=\"Heading${i + 1}\"><w:name w:val=\"heading ${i + 1}\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>")
                append("<w:pPr><w:keepNext/><w:spacing w:before=\"${if (i == 0) 120 else 280}\" w:after=\"100\"/><w:outlineLvl w:val=\"$i\"/></w:pPr><w:rPr><w:b/><w:color w:val=\"1F2A44\"/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/></w:rPr></w:style>")
            }
            append("<w:style w:type=\"paragraph\" w:styleId=\"ListParagraph\"><w:name w:val=\"List Paragraph\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"60\"/></w:pPr></w:style>")
            append("<w:style w:type=\"paragraph\" w:styleId=\"Quote\"><w:name w:val=\"Quote\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:pBdr><w:left w:val=\"single\" w:sz=\"18\" w:space=\"10\" w:color=\"BFC5D2\"/></w:pBdr><w:ind w:left=\"360\"/></w:pPr><w:rPr><w:i/><w:color w:val=\"555F73\"/></w:rPr></w:style>")
            append("<w:style w:type=\"paragraph\" w:styleId=\"Code\"><w:name w:val=\"Code\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F3F5F9\"/><w:spacing w:line=\"240\" w:lineRule=\"auto\"/></w:pPr><w:rPr><w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:cs=\"Courier New\"/><w:sz w:val=\"19\"/></w:rPr></w:style>")
            append("<w:style w:type=\"character\" w:styleId=\"Hyperlink\"><w:name w:val=\"Hyperlink\"/><w:rPr><w:color w:val=\"1A56C4\"/><w:u w:val=\"single\"/></w:rPr></w:style></w:styles>")
        }
    }
}
