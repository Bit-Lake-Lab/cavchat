package com.bitlakelab.cavchat.feature.workspace

import com.bitlakelab.cavs.mesh.ToolSpec
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What a model is told so it can make files. */
object WorkspacePrompts {
    val system = """
        You can create files for the user. Write the whole file in a fenced code block that starts with its type and its name; the app saves it, shows it and lets the user download it. Two examples:
        ```xlsx sales.xlsx
        # Sheet: Sales
        Month,Income,Costs,Profit
        January,1200,800,=B2-C2
        February,1500,900,=B3-C3
        Total,=SUM(B2:B3),=SUM(C2:C3),=SUM(D2:D3)
        ```
        ```html index.html
        <!DOCTYPE html>
        <html>...</html>
        ```
        What to write in each type:
        - xlsx (Excel): the rows as CSV, with formulas. Not HTML, not code.
        - docx (Word) and pdf: the text, in Markdown.
        - pptx (PowerPoint): Markdown; each slide is "# Title" and then its bullet points.
        - html: a web page, app or game, complete in one file with its CSS and JavaScript inside. It has no internet: no CDN, web fonts or remote images.
        - Any other text file (csv, py, js, json, svg, md...): its content.
        Create a file only when the user wants one, in the type they ask for, and never say you cannot. Write all of it, with no "..." or placeholders, then one short sentence. Answer everything else normally, without code blocks.
    """.trimIndent()

    val toolNames = setOf("list_files", "read_file", "edit_file")

    /**
     * Reading and changing [files], the paths there are; given only once the conversation has some.
     * The paths are in the schema, and the calls are strict: a runtime with `structured-output` lets
     * the models it can hold write no other. For the rest it is a hint.
     */
    fun tools(files: List<String>): List<ToolSpec> {
        val path = buildJsonObject {
            put("type", "string")
            put("description", "The file name.")
            if (files.size in 1..MAX_LISTED) putJsonArray("enum") { files.forEach { add(it) } }
        }.toString()
        return listOf(
            ToolSpec("list_files", "Lists the files of this chat.", """{"type":"object","properties":{},"additionalProperties":false}""", strict = true),
            ToolSpec("read_file", "Reads a file of this chat.", """{"type":"object","properties":{"path":$path},"required":["path"],"additionalProperties":false}""", strict = true),
            ToolSpec(
                "edit_file",
                "Changes a small piece of a file of this chat. For large changes write the whole file again in a fenced block instead.",
                """{"type":"object","properties":{"path":$path,"old_text":{"type":"string","description":"The exact text to replace, found once in the file."},"new_text":{"type":"string","description":"The text to put in its place."}},"required":["path","old_text","new_text"],"additionalProperties":false}""",
                strict = true,
            ),
        )
    }

    private const val MAX_LISTED = 40

    const val TOOLS_NOTE = "To change one of your files a little, use the tool edit_file; to create one, write it in a fenced block, not with a tool."

    private class Asked(val words: Regex, val extension: String, val note: String)

    private fun asked(words: String, extension: String, note: String) = Asked(Regex("\\b(?:$words)\\b", RegexOption.IGNORE_CASE), extension, note)

    private val types = listOf(
        asked("excel|xlsx|spreadsheets?|hojas? de c[aá]lculo|planillas?|planilhas?|tableur", "xlsx", "Write it in one ```xlsx block, as CSV rows with formulas."),
        asked("power ?point|pptx|slides?|diapositivas?|presentation|presentaci[oó]n|apresenta[cç][aã]o", "pptx", "Write it in one ````pptx block, in Markdown: each slide is \"# Title\" and then 3 to 5 bullet points."),
        asked("word|docx", "docx", "Write it in one ````docx block, in Markdown."),
        asked("pdf", "pdf", "Write it in one ````pdf block, in Markdown."),
        asked("web ?(?:page|site|app)s?|webs?|website|html|p[aá]ginas? web|landing|games?|juegos?", "html", "Write it in one ```html index.html block, complete, with its CSS and JavaScript inside."),
    )

    /**
     * What goes after [message] when it names a type of file: the smallest models forget [system]
     * by then, and say they cannot make one. Null when it names none, or more than one.
     */
    fun reminder(message: String): String? = asked(message)?.note

    /** The extension of the one type of file [message] asks for, if it does. */
    fun askedType(message: String): String? = asked(message)?.extension

    private fun asked(message: String): Asked? =
        if (question.containsMatchIn(message)) null else types.filter { it.words.containsMatchIn(message) }.singleOrNull()

    /** A question about files ("how do I open a PDF?"), not one for them. */
    private val question = Regex("^[\\s¿¡]*(?:how|what|why|which|when|who|where|c[oó]mo|qu[eé]|por qu[eé]|cu[aá]l(?:es)?|cu[aá]ndo|qui[eé]n|d[oó]nde|comment|pourquoi|quel(?:le)?|wie|was|warum|qual|porqu[eê]|come|perch[eé])(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)

    private val words = Regex(
        "\\b(?:files?|archivos?|ficheros?|fichiers?|datei(?:en)?|arquivos?|documentos?|documents?|download|descarg\\w*|excel|spreadsheets?|hojas? de c[aá]lculo|planillas?|planilhas?|" +
            "csv|xlsx|word|docx|pdf|power ?point|pptx|slides?|diapositivas?|present(?:ation|aci[oó]n)e?s?|apresenta[cç][aã]o|html|svg|css|javascript|programas?|herramientas?|web ?(?:page|site|app)s?|webs?|website|p[aá]ginas?|sitios?|pages?|seiten?|sito|foglio|feuilles?|tableur|tabellen?|" +
            "landing|apps?|aplicaci[oó]n|games?|juegos?|jogos?|jeux?|spiele?|gioc(?:o|hi)|dashboards?|markdown|json|scripts?|calculator|calculadora|tabla|table)\\b|\\.(?:html?|css|js|py|csv|json|xlsx|docx|pdf|pptx|md|txt|svg|sql|sh|kt|java|xml|ya?ml)\\b",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Whether [message] may ask for a file. Only then does a model get [system], which costs time
     * on a phone and makes small models put plain answers in blocks. In an alphabet these words do
     * not cover, it may.
     */
    fun mayWantFile(message: String): Boolean = words.containsMatchIn(message) || message.any { it.isLetter() && it.code > 0x24F && !it.isSurrogate() }
}
