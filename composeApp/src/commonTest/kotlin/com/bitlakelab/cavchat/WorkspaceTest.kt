package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.FileOutput
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.workspace.AnswerPart
import com.bitlakelab.cavchat.feature.workspace.Calculator
import com.bitlakelab.cavchat.feature.workspace.Cell
import com.bitlakelab.cavchat.feature.workspace.ChatFiles
import com.bitlakelab.cavchat.feature.workspace.FileBlocks
import com.bitlakelab.cavchat.feature.workspace.Formula
import com.bitlakelab.cavchat.feature.workspace.NumberStyle
import com.bitlakelab.cavchat.feature.workspace.Pdf
import com.bitlakelab.cavchat.feature.workspace.Pptx
import com.bitlakelab.cavchat.feature.workspace.PreviewServer
import com.bitlakelab.cavchat.feature.workspace.SheetText
import com.bitlakelab.cavchat.feature.workspace.Workspace
import com.bitlakelab.cavchat.feature.workspace.WorkspaceException
import com.bitlakelab.cavchat.feature.workspace.WorkspacePrompts
import com.bitlakelab.cavchat.platform.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The files a model writes in its answers: found in the text, kept in the chat's folder, built into Office files. */
class WorkspaceTest {
    private fun files(text: String) = FileBlocks.split(text).filterIsInstance<AnswerPart.File>()

    @Test
    fun aNamedBlockIsAFileAndTheRestIsText() {
        val parts = FileBlocks.split("Here it is:\n\n```html index.html\n<p>hi</p>\n```\n\nEnjoy.")
        assertEquals(listOf(AnswerPart.Text("Here it is:"), AnswerPart.File("index.html", "<p>hi</p>", true), AnswerPart.Text("Enjoy.")), parts)
    }

    @Test
    fun theWaysModelsNameAFile() {
        for (info in listOf("html index.html", "html:index.html", "index.html", "html filename=index.html", "html title=\"index.html\"", "html file: index.html", "{html name='index.html'}")) {
            assertEquals("index.html", FileBlocks.fileName(info), info)
        }
        assertEquals("monthly budget.xlsx", FileBlocks.fileName("xlsx monthly budget.xlsx"))
        assertEquals("src/app.js", FileBlocks.fileName("js src/app.js"))
        for (info in listOf("", "html", "python", "kotlin showLineNumbers", "js {1,3}", "e.g.")) assertNull(FileBlocks.fileName(info), info)
    }

    @Test
    fun noNameLeavesTheFolder() {
        for (bad in listOf("../x.html", "a/../../x.html", ".ssh/x.txt", "C:/x.html", "con.txt", "x.exe", "a\u0000.txt", "..\\x.html", ".html")) assertNull(FileBlocks.clean(bad), bad)
        assertEquals("etc/x.html", FileBlocks.clean("/etc/x.html"), "an absolute path is inside the folder")
    }

    @Test
    fun aFileStillBeingWrittenIsOpen() {
        assertEquals(AnswerPart.File("index.html", "<p>h", false), files("```html index.html\n<p>h").single())
        // the name itself may still be coming
        assertTrue(files("```html index.htm").isEmpty())
    }

    @Test
    fun aWholePageWithoutANameIsIndexHtmlAndASnippetIsNot() {
        assertEquals("index.html", files("```html\n<!DOCTYPE html>\n<html></html>\n```").single().name)
        assertTrue(files("```html\n<b>bold</b>\n```").isEmpty())
        assertTrue(files("```python\nprint(1)\n```").isEmpty())
        assertEquals("Gastos de 2026.xlsx", files("```csv\n# Sheet: Gastos de 2026\nA,1\n```").single().name)
        assertEquals("Las abejas.pptx", files("```pptx\n# ¿Las abejas?\nHola\n```").single().name)
        assertEquals("spreadsheet.xlsx", files("```xlsx\n# Sheet: Sheet1\nA,1\n```").single().name)
        assertEquals("spreadsheet.xlsx", files("```xlsx\nA,1\n```").single().name)
        assertTrue(files("```csv\nA,1\n```").isEmpty())
    }

    @Test
    fun aPagesNamelessStyleAndScriptTakeTheNamesItAsksFor() {
        val page = "```html\n<!DOCTYPE html><link rel=\"stylesheet\" href=\"style.css\"><script src=\"https://cdn.example/x.js\"></script><script src=\"js/app.js\"></script>\n```\n"
        assertEquals(listOf("index.html", "style.css", "js/app.js"), files(page + "```css\nb{}\n```\n```javascript\nlet a\n```\n```js\nextra\n```").map { it.name })
        assertTrue(files("```css\nb{}\n```").isEmpty())
    }

    @Test
    fun aMessageThatNamesATypeIsRemindedHowToWriteIt() {
        assertTrue("xlsx" in WorkspacePrompts.reminder("Hazme un Excel con mis gastos")!!)
        assertTrue("index.html" in WorkspacePrompts.reminder("Make a web page")!!)
        assertNull(WorkspacePrompts.reminder("a PDF and an Excel"))
        assertNull(WorkspacePrompts.reminder("change the title"))
        assertNull(WorkspacePrompts.reminder("¿Cómo abro un PDF?"))
    }

    @Test
    fun aDocumentWrittenInTheOpenBecomesTheFileAsked() {
        val slides = "# Bees\nIntro\n\n# Honey\n- Sweet"
        assertEquals(slides, files(FileBlocks.adopt("Here it is:\n\n$slides", "pptx")!!).single().content)
        assertEquals("Bees.pptx", files(FileBlocks.adopt("Sure:\n```markdown\n$slides\n```\nDone.", "pptx")!!).single().name)
        val letter = "# Cover letter\n\nDear baker,\n\nI have baked bread every morning for ten years and would like to work with you."
        assertEquals(letter, files(FileBlocks.adopt("$letter\n\n```docx\n```", "docx")!!).single().content)
        assertNull(FileBlocks.adopt("I cannot do that.", "pptx"))
        assertNull(FileBlocks.adopt(slides, "html"))
        assertNull(FileBlocks.adopt("```pptx a.pptx\n$slides\n```", "pptx"))
    }

    @Test
    fun aDocumentKeepsTheFencesInsideIt() {
        val f = files("```md README.md\n# Use\n```sh\nmake\n```\nDone\n```\nBye")
        assertEquals("# Use\n```sh\nmake\n```\nDone", f.single().content)
        assertEquals("a\n```\nb\n```", files("````md x.md\na\n```\nb\n```\n````").single().content)
    }

    // --- spreadsheets

    private fun shown(text: String) = SheetText.parse(text).let { b ->
        val c = Calculator(b)
        b.sheets.mapIndexed { i, s -> s.rows.indices.map { r -> (0 until s.columns).map { SheetText.shown(b, c, i, r, it) } } }
    }

    @Test
    fun rowsBecomeTypedCellsAndFormulasAreWorkedOut() {
        val b = SheetText.parse("# Sheet: Budget\nItem,Cost,When\nRent,\"$1,200.50\",2026-12-01\nFood,300,\nCode,007,\nShare,12.5%,\nTotal,=SUM(B2:B3),\n# Sheet: Budget\nx")
        assertEquals(listOf("Budget", "Budget 2"), b.sheets.map { it.name })
        val rows = b.sheets[0].rows
        assertEquals(Cell.Number(1200.5, NumberStyle.Dollars), rows[1][1])
        assertEquals(Cell.Number(46357.0, NumberStyle.Date), rows[1][2])
        assertEquals(Cell.Text("007"), rows[3][1], "a code keeps its zeros")
        assertEquals(Cell.Number(0.125, NumberStyle.Percent), rows[4][1])
        assertEquals(1500.5, Calculator(b).value(0, 5, 1))
        assertTrue(b.sheets[0].hasHeader)
    }

    @Test
    fun aFormulaKeepsItsCommasAndASpanishOneIsTranslated() {
        assertEquals(listOf(listOf("3", "4", "7", "big")), shown("3,4,=SUM(A1,B1),=IF(A1>2,\"big\",\"small\")")[0])
        assertEquals("SUM(A1:A2)", Formula.normalize("=SUMA(A1:A2)"))
        assertEquals("IF(A1>1,2,3)", Formula.normalize("=SI(A1>1;2;3)"))
        assertEquals("'My sheet'!A1*2", Formula.normalize("='My sheet'!A1*2"))
        for (broken in listOf("=SUM(A1", "=A1+", "==", "=hello world", "=1,2")) assertNull(Formula.normalize(broken), broken)
        assertEquals(Cell.Text("=SUM(A1"), SheetText.cell("=SUM(A1"), "a broken one is text, not a broken workbook")
    }

    @Test
    fun formulasReadOtherSheetsAndACircleHasNoResult() {
        val s = shown("# Sheet: A\n10\n20\n# Sheet: B\n=SUM(A!A1:A2)*2,=ROUND(10/3;2),=B2,=1/0\n=A2,=B1")
        assertEquals(listOf("60", "3.33"), s[1][0].take(2))
        val b = SheetText.parse("=B1,=A1")
        assertNull(Calculator(b).value(0, 0, 0))
        assertEquals(-4.0, Calculator(SheetText.parse("=-2*2")).value(0, 0, 0))
        assertEquals("0.3", shown("=0.1+0.2")[0][0][0])
        assertEquals(listOf("5", "2", "30"), shown("a,10\nb,20\na,-5\n=SUMIF(A1:A3,\"a\",B1:B3),=COUNTIF(A1:A3,\"a\"),=SUMIF(B1:B3,\">0\")")[0][3])
    }

    @Test
    fun otherWaysToWriteATable() {
        assertEquals(listOf(listOf("A", "B"), listOf("1", "2")), shown("| A | B |\n|---|---|\n| 1 | 2 |")[0])
        assertEquals(listOf(listOf("A", "B"), listOf("1", "2,5")), shown("A;B\n1;2,5")[0])
        assertEquals("line\nbreak", (SheetText.parse("\"line\nbreak\",x").sheets[0].rows[0][0] as Cell.Text).value)
    }

    @Test
    fun columnsAreNamedAsInExcel() {
        assertEquals(listOf("A", "Z", "AA", "AZ", "BA", "ZZ", "AAA"), listOf(0, 25, 26, 51, 52, 701, 702).map(Formula::column))
    }

    // --- documents

    @Test
    fun slidesStartAtHeadingsOrRules() {
        assertEquals(listOf("Cover", "One", "Two"), Pptx.slides("# Cover\nSubtitle\n\n## One\n- a\n\n## Two\n- b").map { it.title })
        assertEquals(listOf("A", "B"), Pptx.slides("# A\n- x\n### Not a slide\n# B").map { it.title })
        assertEquals(2, Pptx.slides("# A\n\n---\n\ntext").size)
    }

    @Test
    fun aPdfSaysWhenItLacksTheLetters() {
        assertFalse(Pdf.unsupported("El niño comió 3 piñas — “sí” 🎉 → 5 €"))
        assertTrue(Pdf.unsupported("Привет"))
        assertTrue(Pdf.write("# Hi\n\ntext").decodeToString().startsWith("%PDF-1.4"))
    }

    // --- the folder

    private fun workspace() = Workspace(Files.join(TestPlatform().dataDir, "w")) { 1L }

    @Test
    fun filesHaveVersionsAndComeBackAfterARestart() {
        val dir = Files.join(TestPlatform().dataDir, "w")
        val w = Workspace(dir) { 1L }
        assertEquals(1, w.write("a/index.html", "one").version)
        assertEquals(1, w.write("a/index.html", "one").version, "the same text is not a new version")
        assertEquals(2, w.write("A/Index.html", "two").version, "the same file whatever its capitals")
        val again = Workspace(dir) { 2L }
        assertEquals("two", again.bytes("a/index.html")!!.decodeToString())
        assertEquals("one", again.source("a/index.html", 1))
        assertEquals(listOf(1, 2), again.versions("a/index.html"))
        again.delete("a/index.html")
        assertTrue(again.list().isEmpty())
        assertNull(again.bytes("a/index.html"))
    }

    @Test
    fun anEditChangesOneExactPieceAndBuildsTheFileAgain() {
        val w = workspace()
        w.write("t.xlsx", "a,1\nb,1")
        assertFailsWith<WorkspaceException> { w.edit("t.xlsx", "1", "2") }
        assertFailsWith<WorkspaceException> { w.edit("t.xlsx", "zz", "2") }
        assertFailsWith<WorkspaceException> { w.edit("none.txt", "a", "b") }
        val f = w.edit("t.xlsx", "b,1", "b,2")
        assertEquals(2, f.version)
        assertEquals("PK", w.bytes("t.xlsx")!!.copyOf(2).decodeToString())
        assertFailsWith<WorkspaceException> { w.write("../../evil.txt", "x") }
    }

    @Test
    fun anOldVersionLeavesTheHistoryOnlyWhenItIsLong() {
        fun answer(text: String) = ChatMessageRecord(role = MessageRole.Assistant, text = "Sure\n\n```html index.html\n$text\n```", outputs = listOf(FileOutput("index.html", 1)))
        val h = listOf(ChatMessageRecord(role = MessageRole.User, text = "a page"), answer("OLD".repeat(50)), answer("NEW".repeat(50)))
        assertEquals(h, ChatFiles.compact(h, 10_000))
        val c = ChatFiles.compact(h, 100)
        assertTrue("OLD" !in c[1].text && "earlier version of index.html" in c[1].text && c[1].text.startsWith("Sure"))
        assertEquals(h[2], c[2])
    }

    @Test
    fun aHalfWrittenScriptWaits() {
        assertEquals("<p>a</p>", ChatFiles.showable("<p>a</p><script>let x ="))
        assertEquals("<script>1</script><p>", ChatFiles.showable("<script>1</script><p>"))
    }

    @Test
    fun aModelIsToldAboutFilesOnlyWhenTheMessageMayAsk() {
        for (yes in listOf("Hazme un Excel con mis gastos", "make a web page with a clock", "crea una página web", "a CSV of planets", "write notes.md", "un juego de la serpiente", "Create a presentation about bees", "表を作って")) assertTrue(WorkspacePrompts.mayWantFile(yes), yes)
        for (no in listOf("Write a haiku about the sea", "¿Cuál es la capital de Francia?", "Explain how a rainbow forms.", "see google.com")) assertFalse(WorkspacePrompts.mayWantFile(no), no)
    }

    @Test
    fun addressesAreDecodedAndStayInside() {
        assertEquals("/a b/ñ.html", PreviewServer.decode("/a%20b/%C3%B1.html"))
        assertNull(PreviewServer.decode("/%2e%2e/x"))
        assertNull(PreviewServer.decode("/a/..%5cx"))
        assertNull(PreviewServer.decode("/%zz"))
        assertNotNull(PreviewServer.decode("/"))
    }
}
