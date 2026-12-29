package com.bitlakelab.cavchat.feature.workspace

import com.bitlakelab.cavchat.ui.markdown.MarkdownInline
import com.bitlakelab.cavchat.ui.markdown.MarkdownParser
import com.bitlakelab.cavchat.ui.markdown.MdBlock
import com.bitlakelab.cavchat.ui.markdown.MdCode
import com.bitlakelab.cavchat.ui.markdown.MdHeading
import com.bitlakelab.cavchat.ui.markdown.MdList
import com.bitlakelab.cavchat.ui.markdown.MdParagraph
import com.bitlakelab.cavchat.ui.markdown.MdQuote
import com.bitlakelab.cavchat.ui.markdown.MdRule
import com.bitlakelab.cavchat.ui.markdown.MdTable

class Slide(val title: String, val blocks: List<MdBlock>)

/** A 16:9 .pptx from Markdown: a slide per top heading (or between `---` lines), the first one the cover. */
object Pptx {
    /** The slides of [markdown]: `---` always starts one, and so does a heading of the highest level used. */
    fun slides(markdown: String): List<Slide> {
        val blocks = MarkdownParser.parse(markdown)
        val top = blocks.filterIsInstance<MdHeading>().minOfOrNull { it.level } ?: 1
        // one # title over ## slides: both start a slide
        val split = if (blocks.count { it is MdHeading && it.level == top } == 1 && blocks.count { it is MdHeading && it.level == top + 1 } > 1) top + 1 else top
        val out = mutableListOf<Slide>()
        var title: String? = null
        var body = mutableListOf<MdBlock>()
        fun flush() {
            if (title != null || body.isNotEmpty()) out += Slide(title.orEmpty(), body)
            title = null
            body = mutableListOf()
        }
        for (b in blocks) when {
            b is MdRule -> flush()
            b is MdHeading && title == null && body.isEmpty() -> title = b.text
            b is MdHeading && b.level <= split -> { flush(); title = b.text }
            else -> body += b
        }
        flush()
        return out.ifEmpty { listOf(Slide("", emptyList())) }
    }

    fun write(markdown: String): ByteArray {
        val slides = slides(markdown)
        val zip = ZipWriter()
        val pre = "application/vnd.openxmlformats-officedocument.presentationml"
        zip.add(
            "[Content_Types].xml",
            Xlsx.HEAD + """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>""" +
                """<Override PartName="/ppt/presentation.xml" ContentType="$pre.presentation.main+xml"/><Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="$pre.slideMaster+xml"/><Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="$pre.slideLayout+xml"/><Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>""" +
                slides.indices.joinToString("") { """<Override PartName="/ppt/slides/slide${it + 1}.xml" ContentType="$pre.slide+xml"/>""" } + "</Types>",
        )
        zip.add("_rels/.rels", rels("officeDocument" to "ppt/presentation.xml"))
        zip.add(
            "ppt/presentation.xml",
            Xlsx.HEAD + """<p:presentation $NS><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>""" +
                slides.indices.joinToString("") { """<p:sldId id="${256 + it}" r:id="rId${it + 3}"/>""" } +
                """</p:sldIdLst><p:sldSz cx="$W" cy="$H"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>""",
        )
        zip.add(
            "ppt/_rels/presentation.xml.rels",
            rels("slideMaster" to "slideMasters/slideMaster1.xml", "theme" to "theme/theme1.xml", *slides.indices.map { "slide" to "slides/slide${it + 1}.xml" }.toTypedArray()),
        )
        zip.add("ppt/theme/theme1.xml", THEME)
        zip.add(
            "ppt/slideMasters/slideMaster1.xml",
            Xlsx.HEAD + """<p:sldMaster $NS><p:cSld><p:bg><p:bgPr><a:solidFill><a:schemeClr val="bg1"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree>$ROOT""" +
                holder(2, "Title", "title", null, M, 420_000, W - 2 * M, 1_000_000) + holder(3, "Body", "body", 1, M, 1_560_000, W - 2 * M, H - 2_000_000) +
                """</p:spTree></p:cSld><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>""" +
                """<p:txStyles><p:titleStyle><a:lvl1pPr algn="l"><a:defRPr sz="3200" b="1"><a:solidFill><a:schemeClr val="tx2"/></a:solidFill><a:latin typeface="+mj-lt"/></a:defRPr></a:lvl1pPr></p:titleStyle><p:bodyStyle>""" +
                (1..5).joinToString("") { l -> """<a:lvl${l}pPr marL="${l * 342_900}" indent="-342900"><a:spcBef><a:spcPts val="700"/></a:spcBef><a:buFont typeface="Arial"/><a:buChar char="•"/><a:defRPr sz="${2200 - l * 200}"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill><a:latin typeface="+mn-lt"/></a:defRPr></a:lvl${l}pPr>""" } +
                """</p:bodyStyle><p:otherStyle/></p:txStyles></p:sldMaster>""",
        )
        zip.add("ppt/slideMasters/_rels/slideMaster1.xml.rels", rels("slideLayout" to "../slideLayouts/slideLayout1.xml", "theme" to "../theme/theme1.xml"))
        zip.add(
            "ppt/slideLayouts/slideLayout1.xml",
            Xlsx.HEAD + """<p:sldLayout $NS type="obj" preserve="1"><p:cSld name="Title and Content"><p:spTree>$ROOT""" +
                holder(2, "Title", "title", null, M, 420_000, W - 2 * M, 1_000_000) + holder(3, "Content", null, 1, M, 1_560_000, W - 2 * M, H - 2_000_000) +
                """</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>""",
        )
        zip.add("ppt/slideLayouts/_rels/slideLayout1.xml.rels", rels("slideMaster" to "../slideMasters/slideMaster1.xml"))
        slides.forEachIndexed { i, s ->
            zip.add("ppt/slides/slide${i + 1}.xml", slide(s, cover = i == 0 && slides.size > 1 && s.blocks.all { it is MdParagraph } && s.blocks.size <= 3))
            zip.add("ppt/slides/_rels/slide${i + 1}.xml.rels", rels("slideLayout" to "../slideLayouts/slideLayout1.xml"))
        }
        return zip.finish()
    }

    private fun rels(vararg to: Pair<String, String>) = Xlsx.HEAD + """<Relationships xmlns="${Xlsx.RELS}">""" +
        to.mapIndexed { i, (type, target) -> """<Relationship Id="rId${i + 1}" Type="${Xlsx.OFFICE}/$type" Target="$target"/>""" }.joinToString("") + "</Relationships>"

    private fun ph(type: String?, idx: Int?) = "<p:ph" + (if (type != null) " type=\"$type\"" else "") + (if (idx != null) " idx=\"$idx\"" else "") + "/>"

    private fun frame(x: Int, y: Int, w: Int, h: Int) = """<a:xfrm><a:off x="$x" y="$y"/><a:ext cx="$w" cy="$h"/></a:xfrm>"""

    private fun holder(id: Int, name: String, type: String?, idx: Int?, x: Int, y: Int, w: Int, h: Int) =
        shape(id, name, ph(type, idx), frame(x, y, w, h) + """<a:prstGeom prst="rect"><a:avLst/></a:prstGeom>""", if (type == "title") "anchor=\"ctr\"" else "", "<a:p><a:r><a:rPr lang=\"en-US\"/><a:t>$name</a:t></a:r></a:p>")

    private fun shape(id: Int, name: String, ph: String, props: String, bodyProps: String, paragraphs: String) =
        """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="$name"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr>$ph</p:nvPr></p:nvSpPr><p:spPr>$props</p:spPr><p:txBody><a:bodyPr $bodyProps><a:normAutofit/></a:bodyPr><a:lstStyle/>$paragraphs</p:txBody></p:sp>"""

    private fun runs(text: String, size: Int, extra: String = ""): String = MarkdownInline.parse(text).joinToString("") { s ->
        val attrs = " sz=\"$size\"" + (if (s.bold || "b" in extra) " b=\"1\"" else "") + (if (s.italic) " i=\"1\"" else "") + (if (s.strike) " strike=\"sngStrike\"" else "")
        val font = if (s.code || "c" in extra) "<a:latin typeface=\"Courier New\"/>" else ""
        s.text.split('\n').joinToString("<a:br/>") { "<a:r><a:rPr lang=\"en-US\"$attrs>$font</a:rPr><a:t>${xml(it)}</a:t></a:r>" }
    }

    private class Line(val text: String, val level: Int, val mark: String, val extra: String = "")

    private fun lines(b: MdBlock, level: Int, out: MutableList<Line>) {
        when (b) {
            is MdParagraph -> out += Line(b.text, level, "")
            is MdHeading -> out += Line(b.text, level, "", "b")
            is MdCode -> b.code.split('\n').forEach { out += Line(it.replace("*", "\\*").replace("_", "\\_").replace("`", "\\`"), level, "", "c") }
            is MdQuote -> b.blocks.forEach { lines(it, level, out) }
            is MdList -> b.items.forEachIndexed { n, item ->
                item.forEachIndexed { i, inner ->
                    if (inner is MdParagraph) out += Line(inner.text, level, if (i > 0) "" else if (b.ordered) "<a:buFont typeface=\"+mj-lt\"/><a:buAutoNum type=\"arabicPeriod\"${if (b.start + n > 1 && n == 0) " startAt=\"${b.start}\"" else ""}/>" else "<a:buFont typeface=\"Arial\"/><a:buChar char=\"•\"/>")
                    else lines(inner, level + 1, out)
                }
            }
            is MdTable, MdRule -> Unit
        }
    }

    private fun slide(s: Slide, cover: Boolean): String {
        val tables = s.blocks.filterIsInstance<MdTable>()
        val text = mutableListOf<Line>().also { o -> s.blocks.forEach { lines(it, 0, o) } }
        val shapes = StringBuilder()
        if (cover) {
            shapes.append(shape(2, "Title", ph("title", null), frame(M, 2_000_000, W - 2 * M, 1_500_000), "anchor=\"b\"", "<a:p><a:pPr algn=\"ctr\"/>${runs(s.title, 4400)}</a:p>"))
            val sub = text.joinToString("") { "<a:p><a:pPr marL=\"0\" indent=\"0\" algn=\"ctr\"><a:buNone/></a:pPr>${runs(it.text, 2200)}</a:p>" }.ifEmpty { "<a:p/>" }
            shapes.append(shape(3, "Subtitle", ph(null, 1), frame(M, 3_650_000, W - 2 * M, 1_400_000), "", sub))
        } else {
            shapes.append(shape(2, "Title", ph("title", null), "", "anchor=\"ctr\"", "<a:p>${runs(s.title, if (s.title.length > 60) 2600 else 3200)}</a:p>"))
            val room = H - 2_000_000
            // the text's height at 20 pt, in lines of about 95 characters: smaller when it would not fit
            val used = text.sumOf { 1 + it.text.length / 95 }
            val fits = if (tables.isEmpty()) 13 else 6
            val size = when { used <= fits -> 2000; used <= fits * 13 / 10 -> 1600; used <= fits * 17 / 10 -> 1300; else -> 1000 }
            if (text.isNotEmpty() || tables.isEmpty()) {
                val h = if (tables.isEmpty()) room else (room * 2 / 5)
                val ps = text.joinToString("") { l ->
                    val m = (l.level + 1) * 342_900
                    val p = if (l.mark.isEmpty()) "<a:pPr marL=\"${l.level * 342_900}\" indent=\"0\"><a:buNone/></a:pPr>" else "<a:pPr marL=\"$m\" indent=\"-342900\">${l.mark}</a:pPr>"
                    "<a:p>$p${runs(l.text, size, l.extra)}</a:p>"
                }.ifEmpty { "<a:p/>" }
                shapes.append(shape(3, "Content", ph(null, 1), frame(M, 1_560_000, W - 2 * M, h), "", ps))
            }
            var y = if (text.isEmpty()) 1_560_000 else 1_560_000 + room * 2 / 5 + 100_000
            tables.forEachIndexed { i, t ->
                val rows = t.rows.size + 1
                val h = ((H - 440_000 - y) / rows / tables.size).coerceIn(230_000, 420_000)
                shapes.append(table(4 + i, t, y, h))
                y += rows * h + 150_000
            }
        }
        return Xlsx.HEAD + """<p:sld $NS><p:cSld><p:spTree>$ROOT$shapes</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"""
    }

    private fun table(id: Int, t: MdTable, y: Int, h: Int): String {
        val cols = t.header.size.coerceAtLeast(1)
        val w = (W - 2 * M) / cols
        val size = if (h < 300_000 || cols > 6) 1100 else 1400
        fun line(side: String) = "<a:$side w=\"9525\"><a:solidFill><a:srgbClr val=\"BFC5D2\"/></a:solidFill></a:$side>"
        val rows = (listOf(t.header) + t.rows).mapIndexed { r, row ->
            "<a:tr h=\"$h\">" + (0 until cols).joinToString("") { c ->
                "<a:tc><a:txBody><a:bodyPr/><a:lstStyle/><a:p>${runs(row.getOrElse(c) { "" }, size, if (r == 0) "b" else "")}</a:p></a:txBody>" +
                    "<a:tcPr marT=\"30000\" marB=\"30000\" anchor=\"ctr\">${listOf("lnL", "lnR", "lnT", "lnB").joinToString("", transform = ::line)}" +
                    (if (r == 0) "<a:solidFill><a:srgbClr val=\"E8ECF4\"/></a:solidFill>" else "<a:noFill/>") + "</a:tcPr></a:tc>"
            } + "</a:tr>"
        }.joinToString("")
        return """<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="$id" name="Table $id"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x="$M" y="$y"/><a:ext cx="${w * cols}" cy="${h * (t.rows.size + 1)}"/></p:xfrm>""" +
            """<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table"><a:tbl><a:tblPr firstRow="1"/><a:tblGrid>${"<a:gridCol w=\"$w\"/>".repeat(cols)}</a:tblGrid>$rows</a:tbl></a:graphicData></a:graphic></p:graphicFrame>"""
    }

    private const val W = 12_192_000
    private const val H = 6_858_000
    private const val M = 700_000
    private const val NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"${Xlsx.OFFICE}\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val ROOT = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"

    private val THEME: String = run {
        fun c(name: String, rgb: String) = "<a:$name><a:srgbClr val=\"$rgb\"/></a:$name>"
        val colors = listOf("dk1" to "1A1F2E", "lt1" to "FFFFFF", "dk2" to "1F2A44", "lt2" to "E8ECF4", "accent1" to "2F6FED", "accent2" to "E4572E", "accent3" to "2A9D8F", "accent4" to "F2B134", "accent5" to "7B5EA7", "accent6" to "5A6B87", "hlink" to "1A56C4", "folHlink" to "6B4FA0")
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        val font = "<a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/>"
        Xlsx.HEAD + """<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="CavChat"><a:themeElements><a:clrScheme name="CavChat">${colors.joinToString("") { c(it.first, it.second) }}</a:clrScheme>""" +
            """<a:fontScheme name="CavChat"><a:majorFont>$font</a:majorFont><a:minorFont>$font</a:minorFont></a:fontScheme><a:fmtScheme name="CavChat"><a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst>""" +
            """<a:lnStyleLst>${"<a:ln w=\"9525\">$fill</a:ln>".repeat(3)}</a:lnStyleLst><a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"""
    }
}
