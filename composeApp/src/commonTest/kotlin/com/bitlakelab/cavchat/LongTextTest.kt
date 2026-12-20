package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.ui.common.LongText
import com.bitlakelab.cavchat.ui.common.grouped
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A message too long to lay out at once shows its start, and its pieces cover it exactly. */
class LongTextTest {
    private fun lines(chars: Int) = buildString { var n = 0; while (length < chars) append("Line ${n++} of a pasted log.\n") }

    private fun assertPieces(text: String, size: Int) {
        val pieces = LongText.pieces(text, size)
        assertEquals(text, pieces.joinToString("") { text.substring(it.first, it.last + 1) }, "the pieces put back together are the text")
        pieces.forEach { r ->
            assertTrue(r.last - r.first + 1 in 1..size, "a piece of ${r.last - r.first + 1} characters")
            assertFalse(text[r.last].isHighSurrogate(), "a piece ending inside a surrogate pair at ${r.last}")
        }
    }

    @Test
    fun aShortMessageIsShownWhole() {
        val text = lines(LongText.INLINE_LIMIT).take(LongText.INLINE_LIMIT)
        assertFalse(LongText.isLong(text))
        assertSame(text, LongText.shown(text))
        assertEquals(listOf(0 until 3), LongText.pieces("abc"))
        assertEquals(emptyList(), LongText.pieces(""))
    }

    @Test
    fun aLongMessageShowsItsStartCutAfterALine() {
        val text = lines(2_500_000)
        assertTrue(LongText.isLong(text))
        val shown = LongText.shown(text)
        assertTrue(shown.length in LongText.INLINE_LIMIT / 2..LongText.INLINE_LIMIT, "shown ${shown.length}")
        assertTrue(text.startsWith(shown))
        assertEquals('\n', text[shown.length], "cut at a line break")
        assertFalse(shown.endsWith("\n"), "without the break: no empty line under the text")
        assertPieces(text, LongText.PIECE)
        LongText.pieces(text).dropLast(1).forEach { assertEquals('\n', text[it.last], "a piece of lines ends after one") }
    }

    @Test
    fun oneHugeLineIsCutAtTheSize() {
        val text = "x".repeat(2_500_001)
        val pieces = LongText.pieces(text)
        assertEquals(2_500_001 / LongText.PIECE + 1, pieces.size)
        assertEquals(LongText.INLINE_LIMIT, LongText.shown(text).length)
        assertPieces(text, LongText.PIECE)
    }

    @Test
    fun aCutNeverSplitsASurrogatePair() {
        // one character first, so every pair straddles an even size
        val text = "a" + "\uD83D\uDE00".repeat(30_000)
        val shown = LongText.shown(text)
        assertFalse(shown.last().isHighSurrogate())
        assertEquals(LongText.INLINE_LIMIT - 1, shown.length)
        assertPieces(text, LongText.PIECE)
        assertPieces(text, 7)
    }

    @Test
    fun countsAreGrouped() {
        assertEquals("7", grouped(7))
        assertEquals("20,000", grouped(20_000))
        assertEquals("2,500,037", grouped(2_500_037))
    }
}
