package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.ui.markdown.MarkdownInline
import com.bitlakelab.iagallery.ui.markdown.MarkdownParser
import com.bitlakelab.iagallery.ui.markdown.MdAlign
import com.bitlakelab.iagallery.ui.markdown.MdCode
import com.bitlakelab.iagallery.ui.markdown.MdHeading
import com.bitlakelab.iagallery.ui.markdown.MdList
import com.bitlakelab.iagallery.ui.markdown.MdParagraph
import com.bitlakelab.iagallery.ui.markdown.MdQuote
import com.bitlakelab.iagallery.ui.markdown.MdRule
import com.bitlakelab.iagallery.ui.markdown.MdSpan
import com.bitlakelab.iagallery.ui.markdown.MdTable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownTest {
    @Test
    fun headingsParagraphsRulesAndQuotes() {
        val blocks = MarkdownParser.parse(
            """
            # Title
            Some text
            on two lines.

            Setext
            ------

            ***

            > quoted **bold**
            > second line
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                MdHeading(1, "Title"),
                MdParagraph("Some text\non two lines."),
                MdHeading(2, "Setext"),
                MdRule,
                MdQuote(listOf(MdParagraph("quoted **bold**\nsecond line"))),
            ),
            blocks,
        )
    }

    @Test
    fun fencedCodeKeepsItsTextAndLanguageAndMayBeOpen() {
        val done = MarkdownParser.parse("Look:\n```kotlin\nfun main() {\n    println(\"*not* bold\")\n}\n```\nAfter.")
        assertEquals(MdParagraph("Look:"), done[0])
        assertEquals(MdCode("kotlin", "fun main() {\n    println(\"*not* bold\")\n}", closed = true), done[1])
        assertEquals(MdParagraph("After."), done[2])
        val streaming = MarkdownParser.parse("```py\nprint(1)\nfor i in")
        assertEquals(listOf(MdCode("py", "print(1)\nfor i in", closed = false)), streaming)
    }

    @Test
    fun listsNestOrderAndHoldBlocks() {
        val blocks = MarkdownParser.parse(
            """
            1. **Tokyo:** big city
               with a lazy line
            2. Kyoto
               - temples
               - gardens
                 1. moss
            3. Code:

               ```sh
               ls -la
               ```
            - other list
            """.trimIndent(),
        )
        val list = blocks[0] as MdList
        assertTrue(list.ordered)
        assertEquals(1, list.start)
        assertEquals(3, list.items.size)
        assertEquals(MdParagraph("**Tokyo:** big city\nwith a lazy line"), list.items[0][0])
        val nested = list.items[1][1] as MdList
        assertEquals(false, nested.ordered)
        assertEquals(listOf(MdParagraph("temples")), nested.items[0])
        val deeper = nested.items[1][1] as MdList
        assertTrue(deeper.ordered)
        assertEquals(MdCode("sh", "ls -la"), list.items[2][1])
        assertEquals(MdList(false, 0, listOf(listOf(MdParagraph("other list")))), blocks[1])
        // a list that starts at 3
        assertEquals(3, (MarkdownParser.parse("3. three\n4. four")[0] as MdList).start)
    }

    @Test
    fun tablesWithAlignmentAndRaggedRows() {
        val t = MarkdownParser.parse("| Place | Days | Cost |\n|:--|:-:|--:|\n| Tokyo | 4 | \$900 |\n| Kyoto | 3 |\n\nAfter")[0] as MdTable
        assertEquals(listOf("Place", "Days", "Cost"), t.header)
        assertEquals(listOf(MdAlign.Start, MdAlign.Center, MdAlign.End), t.align)
        assertEquals(listOf(listOf("Tokyo", "4", "\$900"), listOf("Kyoto", "3", "")), t.rows)
        // no separator yet (streaming): a paragraph
        assertEquals(listOf(MdParagraph("| Place | Days |")), MarkdownParser.parse("| Place | Days |"))
    }

    @Test
    fun inlineStyles() {
        assertEquals(
            listOf(
                MdSpan("A "), MdSpan("bold", bold = true), MdSpan(" and "), MdSpan("italic", italic = true), MdSpan(", "),
                MdSpan("code", code = true), MdSpan(", "), MdSpan("gone", strike = true), MdSpan(", "),
                MdSpan("site", link = "https://example.com"), MdSpan("."),
            ),
            MarkdownInline.parse("A **bold** and *italic*, `code`, ~~gone~~, [site](https://example.com)."),
        )
        assertEquals(listOf(MdSpan("both", bold = true, italic = true)), MarkdownInline.parse("***both***"))
        assertEquals(listOf(MdSpan("snake_case_name and 2 * 3 * 4")), MarkdownInline.parse("snake_case_name and 2 * 3 * 4"))
        assertEquals(listOf(MdSpan("*literal*")), MarkdownInline.parse("\\*literal\\*"))
        assertEquals(
            listOf(MdSpan("See "), MdSpan("https://bitlakelab.com/a", link = "https://bitlakelab.com/a"), MdSpan(".")),
            MarkdownInline.parse("See https://bitlakelab.com/a."),
        )
        assertEquals(listOf(MdSpan("x ** y")), MarkdownInline.parse("x ** y"))
        assertEquals("Tokyo: big", MarkdownInline.plain("**Tokyo:** big"))
    }

    @Test
    fun streamingTextStylesAnOpenMarker() {
        assertEquals(listOf(MdSpan("5. "), MdSpan("Nara", bold = true)), MarkdownInline.parse("5. **Nara", streaming = true))
        assertEquals(listOf(MdSpan("5. **Nara")), MarkdownInline.parse("5. **Nara"))
        assertEquals(listOf(MdSpan("run "), MdSpan("ls -", code = true)), MarkdownInline.parse("run `ls -", streaming = true))
    }
}
