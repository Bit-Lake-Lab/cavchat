package com.bitlakelab.cavchat.workspace

import com.bitlakelab.cavchat.feature.workspace.FileKind
import org.w3c.dom.Document
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The files built from a model's text are whole: every part of the archives reads as XML, and every
 * part named by another is there. With CAVCHAT_OFFICE_SAMPLES=<folder> the samples are left there,
 * to open in Office, LibreOffice or a script.
 */
class OfficeFilesTest {
    private val document = """
        # Informe & "análisis" <2026>

        Un párrafo con **negrita**, *cursiva*, `código`, ~~tachado~~ y un [enlace](https://example.com/?a=1&b=2). Texto largo ${"que sigue y sigue ".repeat(20)}

        ## Lista

        - Uno
          - Dentro
        - Dos

        1. Primero
        2. Segundo

        > Una cita con ñ, €, “comillas” y 🎉

        | Producto | Precio |
        |:--|--:|
        | Café | 3.50 € |
        | Té \| verde | 2 |

        ```python
        def f(x):
            return "(\\)" + x
        ```

        ---

        Fin.
    """.trimIndent()

    private val samples = mapOf(
        "budget.xlsx" to "# Sheet: Gastos\nConcepto,Importe,Fecha,Parte\nAlquiler,\"$1,200.50\",2026-12-01,60%\nComida <&>,$300,2026-12-05,40%\nTotal,=SUM(B2:B3),,=SUM(D2:D3)\n# Sheet: Resumen\nTotal,=Gastos!B4\nNota,\"dos\nlíneas\"\nGrande,=IF(B1>1000,\"sí\",\"no\")\nRaro,=UNKNOWN(1)",
        "empty.xlsx" to "",
        "report.docx" to document,
        "report.pdf" to document + "\n\n" + (1..120).joinToString("\n\n") { "Párrafo $it con texto suficiente para llenar varias páginas del documento." },
        "talk.pptx" to "# Las abejas\nPor qué importan\n\n## Datos\n- **Uno** & dos\n  - Dentro\n- Tres\n\n1. a\n2. b\n\n## Tabla\n| A | B |\n|---|---|\n| 1 | 2 |\n\n## Código\n```\nx = 1 < 2\n```",
        "empty.pptx" to "",
        "empty.docx" to "",
        "empty.pdf" to "",
    )

    private fun xml(b: ByteArray): Document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(b))

    private fun entries(b: ByteArray): Map<String, ByteArray> = ZipInputStream(ByteArrayInputStream(b)).use { z -> generateSequence { z.nextEntry }.associate { it.name to z.readAllBytes() } }

    @Test
    fun everyPartIsThereAndReads() {
        for ((name, source) in samples) {
            val bytes = FileKind.build(name, source)
            System.getenv("CAVCHAT_OFFICE_SAMPLES")?.let { File(it, name).writeBytes(bytes) }
            if (name.endsWith(".pdf")) continue
            val parts = entries(bytes)
            parts.forEach { (part, b) -> runCatching { xml(b) }.onFailure { throw AssertionError("$name: $part: ${it.message}\n${b.decodeToString()}") } }
            val types = xml(parts.getValue("[Content_Types].xml")).getElementsByTagName("Override")
            for (i in 0 until types.length) assertTrue(types.item(i).attributes.getNamedItem("PartName").nodeValue.drop(1) in parts, name)
            parts.filterKeys { it.endsWith(".rels") }.forEach { (rels, b) ->
                val base = rels.substringBefore("_rels/")
                val list = xml(b).getElementsByTagName("Relationship")
                for (i in 0 until list.length) {
                    val a = list.item(i).attributes
                    if (a.getNamedItem("TargetMode") != null) continue
                    val target = File("/$base", a.getNamedItem("Target").nodeValue).toPath().normalize().toString().drop(1)
                    assertTrue(target in parts, "$name: $rels -> $target")
                }
            }
        }
    }

    @Test
    fun theWorkbookHoldsResultsWithItsFormulas() {
        val sheet = entries(FileKind.build("budget.xlsx", samples.getValue("budget.xlsx"))).getValue("xl/worksheets/sheet1.xml").decodeToString()
        assertTrue("<c r=\"B4\" s=\"5\"><f>SUM(B2:B3)</f><v>1500.5</v></c>" in sheet, sheet)
    }

    @Test
    fun aPdfsTableOfObjectsPointsAtThem() {
        val pdf = FileKind.build("report.pdf", samples.getValue("report.pdf")).decodeToString()
        val start = Regex("startxref\n(\\d+)").find(pdf)!!.groupValues[1].toInt()
        assertTrue(pdf.startsWith("xref", start))
        val offsets = Regex("(\\d{10}) 00000 n").findAll(pdf).map { it.groupValues[1].toInt() }.toList()
        offsets.forEachIndexed { i, o -> assertTrue(pdf.startsWith("${i + 1} 0 obj", o), "object ${i + 1}") }
        assertTrue(Regex("/Type/Page/").findAll(pdf).count() > 2)
        Regex("/Length (\\d+)>>\nstream\n").findAll(pdf).forEach { m -> assertTrue(pdf.startsWith("endstream", m.range.last + 1 + m.groupValues[1].toInt())) }
        assertEquals(pdf.length, pdf.encodeToByteArray().size, "the file is ASCII, so lengths in characters are bytes")
    }
}
