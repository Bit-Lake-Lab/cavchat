package com.bitlakelab.cavchat.feature.workspace

/** How a number shows. */
enum class NumberStyle { Plain, Thousands, Percent, Dollars, Euros, Date }

sealed interface Cell {
    data object Empty : Cell
    data class Text(val value: String) : Cell
    data class Number(val value: Double, val style: NumberStyle = NumberStyle.Plain) : Cell
    data class Logical(val value: Boolean) : Cell
    /** [source] without its =, already checked ([Formula.normalize]). */
    data class Formula(val source: String) : Cell
}

class Sheet(val name: String, val rows: List<List<Cell>>) {
    val columns: Int = rows.maxOfOrNull { it.size } ?: 0
    /** The first row names the columns: text in every cell, with rows under it. */
    val hasHeader: Boolean = rows.size > 1 && rows[0].isNotEmpty() && rows[0].all { it is Cell.Text }
}

class Workbook(val sheets: List<Sheet>)

/**
 * A workbook as a model writes it: rows as CSV, each sheet after a line `# Sheet: Name`. It also
 * takes what models write instead: tabs or semicolons, a Markdown table, a formula with commas and
 * no quotes.
 */
object SheetText {
    private val sheetLine = Regex("^#+\\s*(?:sheet|hoja|tab)\\s*\\d*\\s*[:\\-]?\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val fileTitle = Regex("^#+\\s*\\S+\\.xlsx$", RegexOption.IGNORE_CASE)
    private const val MAX_CELL = 32_767

    fun parse(text: String): Workbook {
        val sheets = mutableListOf<Pair<String, StringBuilder>>()
        for (line in text.replace("\r\n", "\n").split('\n')) {
            val m = sheetLine.find(line.trim())
            if (m != null) { sheets += m.groupValues[1].trim().trim('"', '*', '`') to StringBuilder(); continue }
            // the file's own name as a title
            if (sheets.isEmpty()) { if (line.isBlank() || fileTitle.matches(line.trim())) continue; sheets += "" to StringBuilder() }
            sheets.last().second.append(line).append('\n')
        }
        if (sheets.isEmpty()) sheets += "" to StringBuilder()
        val used = mutableSetOf<String>()
        return Workbook(
            sheets.mapIndexed { i, (name, body) ->
                Sheet(sheetName(name, i, used), records(body.toString()).map { r -> r.map(::cell) })
            },
        )
    }

    /** A name Excel takes: 31 characters, none of []:*?/\, no other sheet's. */
    private fun sheetName(name: String, index: Int, used: MutableSet<String>): String {
        val base = name.map { if (it in "[]:*?/\\" || it < ' ') ' ' else it }.joinToString("").trim().trim('\'').take(31).trim().ifEmpty { "Sheet${index + 1}" }
        var n = base
        var k = 2
        while (!used.add(n.lowercase())) { val tail = " $k"; n = base.take(31 - tail.length) + tail; k++ }
        return n
    }

    fun records(text: String): List<List<String>> {
        val lines = text.trim('\n').lines()
        val rows = if (lines.count { it.isNotBlank() } > 0 && lines.filter { it.isNotBlank() }.all { it.trim().startsWith("|") }) {
            lines.filter { it.isNotBlank() }.map { com.bitlakelab.cavchat.ui.markdown.MarkdownParser.splitRow(it) }
                .filterNot { r -> r.all { c -> c.isNotEmpty() && c.all { it == '-' || it == ':' } } }
        } else {
            csv(text.trim('\n'), separator(lines.firstOrNull { it.isNotBlank() }.orEmpty()))
        }
        return rows.dropLastWhile { r -> r.all { it.isBlank() } }
    }

    private fun separator(line: String): Char {
        var quoted = false
        val counts = mutableMapOf(',' to 0, ';' to 0, '\t' to 0)
        for (c in line) { if (c == '"') quoted = !quoted else if (!quoted && c in counts) counts[c] = counts.getValue(c) + 1 }
        return if (counts.getValue('\t') > 0) '\t' else if (counts.getValue(';') > counts.getValue(',')) ';' else ','
    }

    private fun csv(text: String, sep: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        var i = 0
        if (text.isBlank()) return rows
        while (true) {
            // one field
            while (i < text.length && text[i] == ' ') i++
            val cur = StringBuilder()
            if (i < text.length && text[i] == '"') {
                i++
                while (i < text.length) {
                    if (text[i] == '"') { if (i + 1 < text.length && text[i + 1] == '"') { cur.append('"'); i += 2; continue }; i++; break }
                    cur.append(text[i++])
                }
                while (i < text.length && text[i] != sep && text[i] != '\n') cur.append(text[i++])
            } else {
                // a formula keeps the separators inside its parentheses
                val formula = i < text.length && text[i] == '='
                var depth = 0
                while (i < text.length && text[i] != '\n' && (text[i] != sep || (formula && depth > 0))) {
                    if (text[i] == '(') depth++ else if (text[i] == ')') depth--
                    cur.append(text[i++])
                }
            }
            row += cur.toString().trim()
            if (i >= text.length || text[i] == '\n') {
                rows += row
                row = mutableListOf()
                if (i >= text.length) return rows
            }
            i++
            if (i >= text.length) { if (row.isNotEmpty()) { row += ""; rows += row }; return rows }
        }
    }

    private val integer = Regex("-?(0|[1-9]\\d{0,14})")
    private val decimal = Regex("-?(0|[1-9]\\d{0,14})\\.\\d{1,15}")
    private val grouped = Regex("-?[1-9]\\d{0,2}(,\\d{3})+(\\.\\d+)?")
    private val date = Regex("(\\d{4})-(\\d{2})-(\\d{2})")

    fun cell(raw: String): Cell {
        val s = raw.trim()
        if (s.isEmpty()) return Cell.Empty
        if (s.length > 1 && s[0] == '=') return Formula.normalize(s)?.let { Cell.Formula(it) } ?: Cell.Text(s)
        number(s)?.let { return Cell.Number(it, if (',' in s) NumberStyle.Thousands else NumberStyle.Plain) }
        if (s.endsWith("%")) number(s.dropLast(1).trim())?.let { return Cell.Number(it / 100, NumberStyle.Percent) }
        val negative = s.startsWith("-")
        val money = s.removePrefix("-").trim()
        val style = if (money.startsWith("$")) NumberStyle.Dollars else if (money.startsWith("€") || money.endsWith("€")) NumberStyle.Euros else null
        if (style != null) number(money.trim('$', '€', ' '))?.let { return Cell.Number(if (negative) -it else it, style) }
        when (s.uppercase()) { "TRUE" -> return Cell.Logical(true); "FALSE" -> return Cell.Logical(false) }
        date.matchEntire(s)?.let { m ->
            val (y, mo, d) = m.destructured
            serial(y.toInt(), mo.toInt(), d.toInt())?.let { return Cell.Number(it.toDouble(), NumberStyle.Date) }
        }
        return Cell.Text(s.take(MAX_CELL))
    }

    private fun number(s: String): Double? = when {
        integer.matches(s) || decimal.matches(s) -> s.toDouble()
        grouped.matches(s) -> s.replace(",", "").toDouble()
        else -> null
    }

    /** Excel's day number (1900-01-01 is 1, with its leap day that never was); null before March 1900. */
    fun serial(year: Int, month: Int, day: Int): Int? {
        val d = runCatching { kotlinx.datetime.LocalDate(year, month, day) }.getOrNull() ?: return null
        val n = d.toEpochDays().toInt() + 25_569
        return n.takeIf { it > 60 }
    }

    /** A cell as a person reads it, with its formula's result when the app can work it out. */
    fun shown(book: Workbook, calc: Calculator, sheet: Int, row: Int, col: Int): String =
        when (val c = book.sheets[sheet].rows.getOrNull(row)?.getOrNull(col)) {
            null, Cell.Empty -> ""
            is Cell.Text -> c.value
            is Cell.Logical -> if (c.value) "TRUE" else "FALSE"
            is Cell.Number -> format(c.value, c.style)
            is Cell.Formula -> when (val v = calc.value(sheet, row, col)) {
                null -> "=" + c.source
                is Double -> Calculator.plain(kotlin.math.round(v * 1e6) / 1e6)
                is Boolean -> if (v) "TRUE" else "FALSE"
                else -> v.toString()
            }
        }

    private fun format(v: Double, style: NumberStyle): String {
        fun money(n: Double): String {
            val cents = kotlin.math.round(kotlin.math.abs(n) * 100).toLong()
            return group((cents / 100).toString()) + "." + (cents % 100).toString().padStart(2, '0')
        }
        val sign = if (v < 0) "-" else ""
        return when (style) {
            NumberStyle.Plain -> Calculator.plain(v)
            NumberStyle.Thousands -> Calculator.plain(kotlin.math.abs(v)).let { sign + group(it.substringBefore('.')) + (if ('.' in it) "." + it.substringAfter('.') else "") }
            NumberStyle.Percent -> Calculator.plain(kotlin.math.round(v * 1e6) / 1e4) + "%"
            NumberStyle.Dollars -> "$sign$" + money(v)
            NumberStyle.Euros -> "$sign€" + money(v)
            NumberStyle.Date -> kotlinx.datetime.LocalDate.fromEpochDays(v.toInt() - 25_569).toString()
        }
    }

    private fun group(digits: String) = digits.reversed().chunked(3).joinToString(",").reversed()
}

/** An .xlsx file: the header row bold and frozen, columns as wide as their text, formulas with their results. */
object Xlsx {
    fun write(book: Workbook): ByteArray {
        val zip = ZipWriter()
        val n = book.sheets.size
        zip.add(
            "[Content_Types].xml",
            HEAD + """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
                (1..n).joinToString("") { """<Override PartName="/xl/worksheets/sheet$it.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } + "</Types>",
        )
        zip.add("_rels/.rels", HEAD + """<Relationships xmlns="$RELS"><Relationship Id="rId1" Type="$OFFICE/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
        zip.add(
            "xl/workbook.xml",
            HEAD + """<workbook xmlns="$MAIN" xmlns:r="$OFFICE"><sheets>""" +
                book.sheets.mapIndexed { i, s -> """<sheet name="${xml(s.name)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }.joinToString("") +
                """</sheets><calcPr calcId="191029" fullCalcOnLoad="1"/></workbook>""",
        )
        zip.add(
            "xl/_rels/workbook.xml.rels",
            HEAD + """<Relationships xmlns="$RELS">""" +
                (1..n).joinToString("") { """<Relationship Id="rId$it" Type="$OFFICE/worksheet" Target="worksheets/sheet$it.xml"/>""" } +
                """<Relationship Id="rId${n + 1}" Type="$OFFICE/styles" Target="styles.xml"/></Relationships>""",
        )
        zip.add("xl/styles.xml", STYLES)
        val calc = Calculator(book)
        book.sheets.forEachIndexed { i, s -> zip.add("xl/worksheets/sheet${i + 1}.xml", sheet(book, calc, i, s)) }
        return zip.finish()
    }

    private fun sheet(book: Workbook, calc: Calculator, index: Int, s: Sheet): String = buildString {
        append(HEAD).append("""<worksheet xmlns="$MAIN">""")
        append("""<sheetViews><sheetView workbookViewId="0"${if (index == 0) " tabSelected=\"1\"" else ""}>""")
        if (s.hasHeader) append("""<pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>""")
        append("</sheetView></sheetViews>")
        if (s.columns > 0) {
            append("<cols>")
            for (c in 0 until s.columns) {
                val longest = s.rows.indices.take(200).maxOf { r -> SheetText.shown(book, calc, index, r, c).length }
                append("""<col min="${c + 1}" max="${c + 1}" width="${(longest + 3).coerceIn(9, 60)}" customWidth="1"/>""")
            }
            append("</cols>")
        }
        append("<sheetData>")
        s.rows.forEachIndexed { r, row ->
            append("""<row r="${r + 1}">""")
            row.forEachIndexed { c, cell ->
                val at = "r=\"${Formula.column(c)}${r + 1}\""
                when (cell) {
                    Cell.Empty -> Unit
                    is Cell.Text -> {
                        val style = if (r == 0 && s.hasHeader) " s=\"1\"" else if ('\n' in cell.value) " s=\"2\"" else ""
                        append("""<c $at$style t="inlineStr"><is><t xml:space="preserve">${xml(cell.value)}</t></is></c>""")
                    }
                    is Cell.Number -> append("""<c $at${styleOf(cell.style)}><v>${cell.value}</v></c>""")
                    is Cell.Logical -> append("""<c $at t="b"><v>${if (cell.value) 1 else 0}</v></c>""")
                    is Cell.Formula -> {
                        val f = "<f>${xml(cell.source)}</f>"
                        val style = styleOf(formulaStyle(s, cell))
                        when (val v = calc.value(index, r, c)) {
                            null -> append("<c $at$style>$f</c>")
                            is Double -> append("<c $at$style>$f<v>$v</v></c>")
                            is Boolean -> append("<c $at t=\"b\">$f<v>${if (v) 1 else 0}</v></c>")
                            else -> append("<c $at t=\"str\">$f<v>${xml(v.toString())}</v></c>")
                        }
                    }
                }
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    /** A formula over amounts of money shows as money, one over percentages as a percentage: the style of the first cell it reads in its sheet. */
    private fun formulaStyle(s: Sheet, f: Cell.Formula): NumberStyle {
        fun first(e: Expr?): Expr.Ref? = when (e) {
            is Expr.Ref -> e
            is Expr.Range -> e.from
            is Expr.Unary -> first(e.of)
            is Expr.Binary -> if (e.op in setOf("+", "-", "*", "/")) first(e.left) ?: first(e.right) else null
            is Expr.Call -> if (e.name in setOf("SUM", "AVERAGE", "MIN", "MAX", "ROUND", "ABS")) first(e.args.firstOrNull()) else null
            else -> null
        }
        val r = first(Formula.parse(f.source))?.takeIf { it.sheet == null } ?: return NumberStyle.Plain
        val style = (s.rows.getOrNull(r.row)?.getOrNull(r.col) as? Cell.Number)?.style ?: NumberStyle.Plain
        return if (style == NumberStyle.Date) NumberStyle.Plain else style
    }

    private fun styleOf(s: NumberStyle) = when (s) {
        NumberStyle.Plain -> ""
        NumberStyle.Thousands -> " s=\"3\""
        NumberStyle.Percent -> " s=\"4\""
        NumberStyle.Dollars -> " s=\"5\""
        NumberStyle.Euros -> " s=\"6\""
        NumberStyle.Date -> " s=\"7\""
    }

    internal const val HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
    internal const val RELS = "http://schemas.openxmlformats.org/package/2006/relationships"
    internal const val OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"

    private val STYLES = HEAD + """<styleSheet xmlns="$MAIN"><numFmts count="4"><numFmt numFmtId="164" formatCode="&quot;${'$'}&quot;#,##0.00"/><numFmt numFmtId="165" formatCode="&quot;€&quot;#,##0.00"/><numFmt numFmtId="166" formatCode="yyyy\-mm\-dd"/><numFmt numFmtId="167" formatCode="0.##%"/></numFmts>""" +
        """<fonts count="2"><font><sz val="11"/><name val="Calibri"/><family val="2"/></font><font><b/><sz val="11"/><name val="Calibri"/><family val="2"/></font></fonts>""" +
        """<fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFE8ECF4"/><bgColor indexed="64"/></patternFill></fill></fills>""" +
        """<borders count="2"><border><left/><right/><top/><bottom/><diagonal/></border><border><left/><right/><top/><bottom style="thin"><color rgb="FF9AA5B8"/></bottom><diagonal/></border></borders>""" +
        """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="8">""" +
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""" +
        """<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1"/>""" +
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>""" +
        listOf(4, 167, 164, 165, 166).joinToString("") { """<xf numFmtId="$it" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" } +
        """</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""
}
