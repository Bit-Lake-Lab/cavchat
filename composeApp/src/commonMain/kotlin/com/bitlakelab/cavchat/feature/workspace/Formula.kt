package com.bitlakelab.cavchat.feature.workspace

import kotlin.math.abs
import kotlin.math.pow

/**
 * A spreadsheet formula, read so that only well-formed ones reach a file (Excel "repairs" a workbook
 * with a broken one) and so their results are stored with them: a phone's file preview shows the
 * stored result, it does not calculate.
 */
sealed interface Expr {
    data class Num(val value: Double) : Expr
    data class Str(val value: String) : Expr
    data class Bool(val value: Boolean) : Expr
    /** A cell, from zero; [sheet] null for the formula's own. */
    data class Ref(val sheet: String?, val col: Int, val row: Int) : Expr
    data class Range(val from: Ref, val to: Ref) : Expr
    data class Call(val name: String, val args: List<Expr?>) : Expr
    data class Unary(val op: Char, val of: Expr) : Expr
    data class Percent(val of: Expr) : Expr
    data class Binary(val op: String, val left: Expr, val right: Expr) : Expr
}

object Formula {
    /** The functions' names in Spanish Excel, which models answering in Spanish write. */
    private val spanish = mapOf(
        "SUMA" to "SUM", "PROMEDIO" to "AVERAGE", "CONTAR" to "COUNT", "CONTARA" to "COUNTA", "SI" to "IF",
        "REDONDEAR" to "ROUND", "SUMAR.SI" to "SUMIF", "CONTAR.SI" to "COUNTIF", "BUSCARV" to "VLOOKUP",
        "Y" to "AND", "O" to "OR", "NO" to "NOT", "HOY" to "TODAY", "CONCATENAR" to "CONCATENATE",
        "SI.ERROR" to "IFERROR", "MEDIANA" to "MEDIAN", "PRODUCTO" to "PRODUCT", "ENTERO" to "INT", "RAIZ" to "SQRT",
    )

    /**
     * [text] (with or without its =) as a file stores it, without the = and with English names and
     * commas; null when it is not a formula a spreadsheet would read.
     */
    fun normalize(text: String): String? {
        val tokens = runCatching { tokens(text.trim().removePrefix("=")) }.getOrNull() ?: return null
        if (runCatching { Parser(tokens).whole() }.isFailure) return null
        return tokens.joinToString("") { it.text }
    }

    fun parse(text: String): Expr? = runCatching { Parser(tokens(text.trim().removePrefix("="))).whole() }.getOrNull()

    private enum class Kind { Num, Str, Name, Ref, Op, Open, Close, Comma }
    private class Token(val kind: Kind, val text: String)

    private val number = Regex("\\d+(\\.\\d+)?([eE][+-]?\\d+)?|\\.\\d+")
    private val ref = Regex("(?:(?:'(?:[^']|'')+'|[\\p{L}_][\\p{L}\\d_.]*)!)?\\$?[A-Za-z]{1,3}\\$?[1-9]\\d{0,6}(?![\\p{L}\\d_(.])")
    private val name = Regex("[\\p{L}_][\\p{L}\\d_.]*")

    private fun tokens(s: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isWhitespace()) { i++; continue }
            if (c == '"') {
                var j = i + 1
                while (true) {
                    require(j < s.length)
                    if (s[j] == '"') { if (j + 1 < s.length && s[j + 1] == '"') j++ else break }
                    j++
                }
                out += Token(Kind.Str, s.substring(i, j + 1))
                i = j + 1
                continue
            }
            val r = ref.matchAt(s, i)
            if (r != null) { out += Token(Kind.Ref, r.value); i = r.range.last + 1; continue }
            val n = number.matchAt(s, i)
            if (n != null) { out += Token(Kind.Num, n.value); i = n.range.last + 1; continue }
            val w = name.matchAt(s, i)
            if (w != null) {
                val up = w.value.uppercase()
                out += Token(Kind.Name, spanish[up] ?: up)
                i = w.range.last + 1
                continue
            }
            val two = s.substring(i, minOf(i + 2, s.length))
            when {
                two == "<=" || two == ">=" || two == "<>" -> { out += Token(Kind.Op, two); i++ }
                c in "+-*/^&=<>:%" -> out += Token(Kind.Op, c.toString())
                c == '(' -> out += Token(Kind.Open, "(")
                c == ')' -> out += Token(Kind.Close, ")")
                c == ',' || c == ';' -> out += Token(Kind.Comma, ",")
                else -> error("unexpected $c")
            }
            i++
        }
        return out
    }

    private class Parser(private val t: List<Token>) {
        private var i = 0
        private fun op(vararg any: String): String? = t.getOrNull(i)?.takeIf { it.kind == Kind.Op && it.text in any }?.text?.also { i++ }
        private fun take(k: Kind): Token { val x = t[i]; require(x.kind == k); i++; return x }

        fun whole(): Expr = compare().also { require(i == t.size) }

        private fun compare(): Expr {
            var l = concat()
            while (true) l = Expr.Binary(op("=", "<", ">", "<=", ">=", "<>") ?: return l, l, concat())
        }
        private fun concat(): Expr {
            var l = sum()
            while (true) l = Expr.Binary(op("&") ?: return l, l, sum())
        }
        private fun sum(): Expr {
            var l = product()
            while (true) l = Expr.Binary(op("+", "-") ?: return l, l, product())
        }
        private fun product(): Expr {
            var l = power()
            while (true) l = Expr.Binary(op("*", "/") ?: return l, l, power())
        }
        private fun power(): Expr {
            var l = unary()
            while (true) l = Expr.Binary(op("^") ?: return l, l, unary())
        }
        private fun unary(): Expr {
            op("-", "+")?.let { return Expr.Unary(it[0], unary()) }
            var e = atom()
            while (op("%") != null) e = Expr.Percent(e)
            return e
        }
        private fun atom(): Expr {
            val x = t[i]
            return when (x.kind) {
                Kind.Num -> { i++; Expr.Num(x.text.toDouble()) }
                Kind.Str -> { i++; Expr.Str(x.text.drop(1).dropLast(1).replace("\"\"", "\"")) }
                Kind.Open -> { i++; compare().also { take(Kind.Close) } }
                Kind.Ref -> {
                    i++
                    val from = cell(x.text)
                    if (op(":") != null) Expr.Range(from, cell(take(Kind.Ref).text)) else from
                }
                Kind.Name -> {
                    i++
                    if (t.getOrNull(i)?.kind != Kind.Open) {
                        return when (x.text) { "TRUE" -> Expr.Bool(true); "FALSE" -> Expr.Bool(false); else -> error("a bare name") }
                    }
                    i++
                    val args = mutableListOf<Expr?>()
                    if (t[i].kind == Kind.Close) { i++; return Expr.Call(x.text, args) }
                    while (true) {
                        args += if (t[i].kind == Kind.Comma || t[i].kind == Kind.Close) null else compare()
                        if (t[i].kind == Kind.Close) { i++; return Expr.Call(x.text, args) }
                        take(Kind.Comma)
                    }
                    @Suppress("UNREACHABLE_CODE") error("")
                }
                else -> error("unexpected ${x.text}")
            }
        }
    }

    private fun cell(text: String): Expr.Ref {
        val sheet = text.substringBeforeLast('!', "").ifEmpty { null }?.let { if (it.startsWith("'")) it.drop(1).dropLast(1).replace("''", "'") else it }
        val a = text.substringAfterLast('!').replace("$", "").uppercase()
        val letters = a.takeWhile { it.isLetter() }
        return Expr.Ref(sheet, letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1, a.drop(letters.length).toInt() - 1)
    }

    /** A, B, … Z, AA: the column [index] from zero. */
    fun column(index: Int): String {
        var n = index + 1
        val s = StringBuilder()
        while (n > 0) { s.insert(0, 'A' + (n - 1) % 26); n = (n - 1) / 26 }
        return s.toString()
    }
}

/** Results of a workbook's formulas: a Double, a String, a Boolean, or null for what this app does not calculate. */
class Calculator(private val book: Workbook) {
    private class Unknown : Exception()

    private val done = HashMap<Triple<Int, Int, Int>, Any?>()
    private val running = HashSet<Triple<Int, Int, Int>>()

    fun value(sheet: Int, row: Int, col: Int): Any? = try { at(sheet, row, col) } catch (_: Unknown) { null }

    /** An empty cell is [Unit]. */
    private fun at(sheet: Int, row: Int, col: Int): Any {
        return when (val c = book.sheets[sheet].rows.getOrNull(row)?.getOrNull(col)) {
            null, Cell.Empty -> Unit
            is Cell.Text -> c.value
            is Cell.Number -> c.value
            is Cell.Logical -> c.value
            is Cell.Formula -> {
                val k = Triple(sheet, row, col)
                if (k in done) return done[k] ?: throw Unknown()
                if (!running.add(k) || running.size > MAX_DEPTH) throw Unknown()
                val v = try { Formula.parse(c.source)?.let { scalar(it, sheet) } } catch (_: Unknown) { null }
                running.remove(k)
                val shown = if (v == Unit) 0.0 else v?.takeUnless { it is Double && !it.isFinite() }
                done[k] = shown
                shown ?: throw Unknown()
            }
        }
    }

    private fun sheet(r: Expr.Ref, own: Int): Int =
        if (r.sheet == null) own else book.sheets.indexOfFirst { it.name.equals(r.sheet, ignoreCase = true) }.also { if (it < 0) throw Unknown() }

    private fun list(e: Expr?, own: Int): List<Any> = when (e) {
        null -> emptyList()
        is Expr.Range -> {
            val s = sheet(e.from, own)
            val rows = minOf(e.from.row, e.to.row)..minOf(maxOf(e.from.row, e.to.row), book.sheets[s].rows.lastIndex)
            val cols = minOf(e.from.col, e.to.col)..minOf(maxOf(e.from.col, e.to.col), MAX_COLUMNS)
            rows.flatMap { r -> cols.map { c -> at(s, r, c) } }
        }
        else -> listOf(scalar(e, own))
    }

    private fun num(v: Any): Double = when (v) {
        is Double -> v
        is Boolean -> if (v) 1.0 else 0.0
        Unit -> 0.0
        is String -> v.trim().toDoubleOrNull() ?: throw Unknown()
        else -> throw Unknown()
    }

    private fun str(v: Any): String = when (v) {
        is Double -> plain(v)
        is Boolean -> if (v) "TRUE" else "FALSE"
        Unit -> ""
        else -> v.toString()
    }

    private fun truth(v: Any): Boolean = if (v is Boolean) v else num(v) != 0.0

    private fun compare(l: Any, r: Any): Int {
        val a = if (l == Unit) (if (r is String) "" else 0.0) else l
        val b = if (r == Unit) (if (a is String) "" else 0.0) else r
        return when {
            a is Double && b is Double -> a.compareTo(b)
            a is String && b is String -> a.lowercase().compareTo(b.lowercase())
            a is Boolean && b is Boolean -> a.compareTo(b)
            else -> throw Unknown()
        }
    }

    private fun scalar(e: Expr, own: Int): Any = when (e) {
        is Expr.Num -> e.value
        is Expr.Str -> e.value
        is Expr.Bool -> e.value
        is Expr.Ref -> at(sheet(e, own), e.row, e.col)
        is Expr.Range -> throw Unknown()
        is Expr.Percent -> num(scalar(e.of, own)) / 100
        is Expr.Unary -> num(scalar(e.of, own)).let { if (e.op == '-') -it else it }
        is Expr.Binary -> {
            val l = scalar(e.left, own)
            val r = scalar(e.right, own)
            when (e.op) {
                "+" -> num(l) + num(r)
                "-" -> num(l) - num(r)
                "*" -> num(l) * num(r)
                "/" -> num(r).let { if (it == 0.0) throw Unknown() else num(l) / it }
                "^" -> num(l).pow(num(r))
                "&" -> str(l) + str(r)
                "=" -> compare(l, r) == 0
                "<>" -> compare(l, r) != 0
                "<" -> compare(l, r) < 0
                ">" -> compare(l, r) > 0
                "<=" -> compare(l, r) <= 0
                else -> compare(l, r) >= 0
            }
        }
        is Expr.Call -> call(e, own)
    }

    private fun call(e: Expr.Call, own: Int): Any {
        fun arg(i: Int): Any = scalar(e.args.getOrNull(i) ?: throw Unknown(), own)
        fun numbers() = e.args.flatMap { list(it, own) }.filterIsInstance<Double>()
        return when (e.name) {
            "SUM" -> numbers().sum()
            "PRODUCT" -> numbers().fold(1.0) { a, b -> a * b }
            "AVERAGE" -> numbers().let { if (it.isEmpty()) throw Unknown() else it.sum() / it.size }
            "MIN" -> numbers().minOrNull() ?: 0.0
            "MAX" -> numbers().maxOrNull() ?: 0.0
            "COUNT" -> numbers().size.toDouble()
            "COUNTA" -> e.args.flatMap { list(it, own) }.count { it != Unit }.toDouble()
            "MEDIAN" -> numbers().sorted().let { if (it.isEmpty()) throw Unknown() else (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
            "IF" -> if (truth(arg(0))) arg(1) else if (e.args.size > 2) arg(2) else false
            "AND" -> e.args.flatMap { list(it, own) }.all(::truth)
            "OR" -> e.args.flatMap { list(it, own) }.any(::truth)
            "NOT" -> !truth(arg(0))
            "ABS" -> abs(num(arg(0)))
            "INT" -> kotlin.math.floor(num(arg(0)))
            "SQRT" -> num(arg(0)).let { if (it < 0) throw Unknown() else kotlin.math.sqrt(it) }
            "ROUND" -> {
                val f = 10.0.pow(if (e.args.size > 1) num(arg(1)) else 0.0)
                val v = num(arg(0))
                // half away from zero, as spreadsheets round; the nudge undoes 1.005 stored as 1.00499…
                val r = kotlin.math.floor(abs(v) * f + 0.5 + 1e-9) / f
                if (v < 0) -r else r
            }
            "CONCATENATE", "CONCAT" -> e.args.flatMap { list(it, own) }.joinToString("", transform = ::str)
            "COUNTIF" -> list(e.args.getOrNull(0), own).count { matches(it, arg(1)) }.toDouble()
            "SUMIF" -> {
                val tested = list(e.args.getOrNull(0), own)
                val summed = if (e.args.size > 2) list(e.args[2], own) else tested
                val rule = arg(1)
                tested.indices.sumOf { i -> if (matches(tested[i], rule)) (summed.getOrNull(i) as? Double) ?: 0.0 else 0.0 }
            }
            else -> throw Unknown()
        }
    }

    private fun matches(v: Any, rule: Any): Boolean {
        if (rule !is String) return v != Unit && v == rule
        val op = listOf("<=", ">=", "<>", "<", ">", "=").firstOrNull { rule.startsWith(it) }.orEmpty()
        val rest = rule.removePrefix(op)
        if ('*' in rest || '?' in rest) throw Unknown()
        val n = rest.toDoubleOrNull()
        val c = if (n != null) (v as? Double)?.compareTo(n) else (v as? String)?.lowercase()?.compareTo(rest.lowercase())
        return when (op) {
            "<" -> c != null && c < 0
            ">" -> c != null && c > 0
            "<=" -> c != null && c <= 0
            ">=" -> c != null && c >= 0
            "<>" -> c != 0
            else -> c == 0
        }
    }

    companion object {
        private const val MAX_DEPTH = 200
        private const val MAX_COLUMNS = 1000

        /** A number without the tail binary fractions leave (0.30000000000000004) or a needless ".0". */
        fun plain(v: Double): String {
            if (v == kotlin.math.floor(v) && abs(v) < 1e15) return v.toLong().toString()
            val f = 1e10
            val r = if (abs(v) < 1e5) kotlin.math.round(v * f) / f else v
            return if (r == kotlin.math.floor(r) && abs(r) < 1e15) r.toLong().toString() else r.toString()
        }
    }
}
