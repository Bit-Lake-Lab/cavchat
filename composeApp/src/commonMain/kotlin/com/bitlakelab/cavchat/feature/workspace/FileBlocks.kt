package com.bitlakelab.cavchat.feature.workspace

/** A piece of an answer: its text, or a file the model wrote in it. */
sealed interface AnswerPart {
    data class Text(val text: String) : AnswerPart
    /** [closed] is false while the model is still writing it (or stopped before its end). */
    data class File(val name: String, val content: String, val closed: Boolean) : AnswerPart
}

/**
 * The files in an answer. A model gives a file as a fenced block that names it on its first line
 * (```` ```html index.html ````): text any model can write, with no tool calls and nothing to
 * escape, that can be shown while it is being written. The other ways models name one are taken
 * too, and a whole HTML page with no name is `index.html`.
 */
object FileBlocks {
    private val fence = Regex("^( {0,3})(`{3,}|~{3,})[ \\t]*([^\\n]*)$")
    private val key = Regex("^(?:file(?:_?name|path)?|name|title|path)\\s*[=:]\\s*", RegexOption.IGNORE_CASE)
    /** Written in Markdown, so their own fences may be inside. */
    private val markdown = setOf("md", "markdown", "docx", "pdf", "pptx")

    fun split(answer: String): List<AnswerPart> {
        if ("```" !in answer && "~~~" !in answer) return listOf(AnswerPart.Text(answer))
        val lines = answer.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<AnswerPart>()
        val text = mutableListOf<String>()
        fun flush() {
            if (text.any { it.isNotBlank() }) out += AnswerPart.Text(text.joinToString("\n").trim('\n'))
            text.clear()
        }
        var i = 0
        while (i < lines.size) {
            val open = fence.matchEntire(lines[i])
            if (open == null || (open.groupValues[2][0] == '`' && '`' in open.groupValues[3])) { text += lines[i++]; continue }
            val mark = open.groupValues[2]
            val info = open.groupValues[3].trim()
            val named = fileName(info)
            val nests = named != null && extension(named) in markdown
            val start = i
            val code = mutableListOf<String>()
            var closed = false
            var inner = false
            i++
            while (i < lines.size) {
                val l = lines[i].trim()
                if (l.length >= mark.length && l.all { it == mark[0] }) {
                    if (!inner) { closed = true; i++; break }
                    inner = false
                } else if (nests && !inner && l.startsWith(mark) && l.length > mark.length) inner = true
                code += lines[i++]
            }
            val content = code.joinToString("\n")
            val name = named ?: unnamed(info, content)?.takeIf { n -> out.none { p -> p is AnswerPart.File && p.name == n } }
                ?: pageParts(info, content, out)
            // the last line may be the start of a name still being written: wait for its end
            if (name == null || (named != null && i >= lines.size && code.isEmpty() && !closed && !answer.endsWith("\n"))) {
                text += lines.subList(start, i)
                continue
            }
            flush()
            out += AnswerPart.File(name, content, closed)
        }
        flush()
        return out
    }

    /** The name of a block that has none but can only be a file: a whole page, or the text of an Office file. */
    private fun unnamed(info: String, content: String): String? = when (val type = info.substringBefore(' ').lowercase()) {
        "xlsx", "excel" -> title(content, "spreadsheet") + ".xlsx"
        "docx", "word" -> title(content, "document") + ".docx"
        "pdf" -> title(content, "document") + ".pdf"
        "pptx", "powerpoint" -> title(content, "presentation") + ".pptx"
        // rows under a sheet's name are a workbook's
        "csv" -> (title(content, "spreadsheet") + ".xlsx").takeIf { sheetName.containsMatchIn(content) }
        else -> "index.html".takeIf { isPage(type, content) }
    }

    private val heading = Regex("(?m)^#{1,3} +\\S")
    private val plainFence = Regex("(?s)^(.*?)(?:^|\\n)(`{3,})(?:markdown|md|text|txt)?[ \\t]*\\n(.*?)\\n\\2[ \\t]*(?:\\n(.*))?$")

    private val emptyFence = Regex("(?m)^`{3,}[^`\\n]*\\n\\s*`{3,}[ \\t]*$")

    /**
     * [text] with the document it holds marked as a file of [extension], for the smallest models:
     * asked for a presentation, they write its slides but not that they are a file. Null when it
     * already has a file or does not read as a document: titles, or a title it starts with.
     */
    fun adopt(text: String, extension: String): String? {
        if (extension !in setOf("docx", "pdf", "pptx") || split(text).any { it is AnswerPart.File && it.content.isNotBlank() }) return null
        val t = text.replace(emptyFence, "").trim()
        val fenced = plainFence.matchEntire(t)?.destructured?.takeIf { (_, _, content) -> isDocument(content.trim()) }
        val start = heading.find(t)?.range?.first ?: return null
        val (before, content, after) = fenced?.let { (b, _, c, a) -> Triple(b, c, a) }
            ?: Triple(t.substring(0, start), t.substring(start), "").takeIf { isDocument(it.second) && (it.first.isBlank() || titles(t) >= 2) } ?: return null
        val document = content.trim().replaceFirst("# Sheet: ", "# ")
        return listOf(before.trim(), "````$extension\n$document\n````", after.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    private fun titles(s: String) = heading.findAll(s).take(2).count()
    private fun isDocument(s: String) = titles(s) >= 2 || (heading.find(s)?.range?.first == 0 && s.length >= 80)

    private val sheetName = Regex("^\\s*# (?:Sheet|Hoja): ")
    private val firstTitle = Regex("^\\s*#+ +(?:(?:Sheet|Hoja): *)?([^\\n]+)\\n")

    /** A name from the title [content] starts with, once its line is whole; else [other]. */
    private fun title(content: String, other: String): String =
        firstTitle.find(content)?.groupValues?.get(1)
            ?.map { if (it.isLetterOrDigit() || it == '-') it else ' ' }?.joinToString("")
            ?.trim()?.replace(Regex(" +"), " ")?.take(60)?.trim()
            ?.takeIf { it.isNotEmpty() && !it.matches(Regex("(?:Sheet|Hoja) ?\\d*")) && clean("$it.txt") != null } ?: other

    private val linked = Regex("<(?:link|script)\\b[^>]*?(?:href|src)\\s*=\\s*[\"']([^\"':?#]+\\.(?:css|js))[\"']", RegexOption.IGNORE_CASE)

    /** A nameless style or script after a page that asks for one by name and has not been given it. */
    private fun pageParts(info: String, content: String, before: List<AnswerPart>): String? {
        val extension = when (info.lowercase()) { "css" -> "css"; "js", "javascript" -> "js"; else -> return null }
        val files = before.filterIsInstance<AnswerPart.File>()
        return files.filter { FileKind.of(it.name) == FileKind.Page }
            .flatMap { p -> linked.findAll(p.content).mapNotNull { clean(it.groupValues[1]) } }
            .firstOrNull { n -> extension(n) == extension && files.none { it.name == n } }
            .takeIf { content.isNotBlank() }
    }

    private fun isPage(info: String, content: String): Boolean {
        if (info.isNotEmpty() && !info.lowercase().startsWith("html")) return false
        val head = content.trimStart().take(15).lowercase()
        return head.startsWith("<!doctype html") || head.startsWith("<html")
    }

    /** The file an opening fence names: `html index.html`, `html:index.html`, `index.html`, `html filename="index.html"`. */
    fun fileName(info: String): String? {
        val s = info.trim().trim('{', '}').trim()
        if (s.isEmpty()) return null
        // the whole rest of the line first (a name may have spaces), then word by word
        val rest = s.substringAfter(' ', "").trim()
        val candidates = listOf(rest, s) + s.split(' ', '\t')
        for (c in candidates) {
            var n = key.replace(c.trim(), "").trim().trim('"', '\'', '`', '*', '(', ')', ',')
            if (':' in n) n = key.replace(n.substringAfter(':'), "").trim().trim('"', '\'')
            clean(n)?.let { return it }
        }
        return null
    }

    /** [name] as a path inside the workspace, or null when it is not one: no way out of the folder, a known kind of file. */
    fun clean(name: String): String? {
        val parts = name.replace('\\', '/').split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.size > 6 || parts.any { it == ".." || it.startsWith('.') || it.length > 100 }) return null
        if (parts.any { p -> p.any { it < ' ' || it in "<>:\"|?*=" } || p.endsWith('.') || p.endsWith(' ') }) return null
        if (parts.any { it.substringBefore('.').uppercase() in reserved }) return null
        if (extension(parts.last()) !in FileKind.known || parts.last().startsWith(".")) return null
        return parts.joinToString("/")
    }

    fun extension(name: String) = name.substringAfterLast('/').substringAfterLast('.', "").lowercase()

    /** Names Windows keeps for devices. */
    private val reserved = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
}

/** What a file is to the app: how it is shown and how it is made. */
enum class FileKind(val extensions: Set<String>) {
    /** Shown running, in the preview. */
    Page(setOf("html", "htm")),
    Image(setOf("svg")),
    Sheet(setOf("xlsx")),
    Table(setOf("csv", "tsv")),
    /** Office files and PDF made from the Markdown the model wrote. */
    Document(setOf("docx", "pdf")),
    Slides(setOf("pptx")),
    Markdown(setOf("md", "markdown")),
    Text(
        setOf(
            "txt", "json", "jsonl", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf", "env", "log", "tex", "srt", "vtt", "ics", "vcf", "css", "scss", "less", "js", "mjs", "cjs", "ts", "tsx", "jsx", "vue",
            "svelte", "py", "ipynb", "rb", "php", "java", "kt", "kts", "swift", "c", "h", "cc", "cpp", "hpp", "cs", "go", "rs", "dart", "lua", "r", "jl", "pl", "scala", "sql", "sh", "bash", "zsh", "ps1", "bat",
            "gradle", "properties", "graphql", "proto", "tf", "gd", "glsl", "wgsl", "diff", "patch", "webmanifest", "rst", "org",
        ),
    );

    /** Whether the file's bytes are made from the text the model wrote, not that text itself. */
    val built: Boolean get() = this == Sheet || this == Document || this == Slides

    companion object {
        val known: Set<String> = entries.flatMap { it.extensions }.toSet()
        fun of(name: String): FileKind = FileBlocks.extension(name).let { e -> entries.firstOrNull { e in it.extensions } ?: Text }

        fun build(name: String, source: String): ByteArray = when (FileBlocks.extension(name)) {
            "xlsx" -> Xlsx.write(SheetText.parse(source))
            "docx" -> Docx.write(source)
            "pdf" -> Pdf.write(source)
            "pptx" -> Pptx.write(source)
            // Excel reads a CSV as UTF-8 only with its mark
            "csv" -> (if (source.all { it.code < 128 }) source else "\uFEFF$source").encodeToByteArray()
            else -> source.encodeToByteArray()
        }

        /** Type for the browser and the share sheet. */
        fun mime(name: String): String = when (FileBlocks.extension(name)) {
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js", "mjs", "cjs" -> "text/javascript"
            "json", "webmanifest" -> "application/json"
            "svg" -> "image/svg+xml"
            "xml" -> "application/xml"
            "csv" -> "text/csv"
            "md", "markdown" -> "text/markdown"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "text/plain"
        }
    }
}
