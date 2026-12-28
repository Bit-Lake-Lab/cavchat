package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.ui.models.ListPager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ListPagerTest {
    @Test
    fun theFirstPageComesInStepsAndTheRestAsTheEndNears() {
        val p = ListPager(page = 10, step = 4, ahead = 3)
        assertEquals(0, p.loaded)
        repeat(3) { assertTrue(p.due(lastVisible = -1, total = 100)); p.next(100) }
        assertEquals(12, p.loaded)
        assertFalse(p.due(lastVisible = 5, total = 100))
        assertTrue(p.due(lastVisible = 9, total = 100))
        p.next(100)
        assertEquals(22, p.loaded)
        assertFalse(p.due(lastVisible = 9, total = 100))
    }

    @Test
    fun neverMoreThanTheListHas() {
        val p = ListPager(page = 10, step = 4)
        repeat(5) { p.next(6) }
        assertEquals(6, p.loaded)
        assertFalse(p.due(lastVisible = 5, total = 6))
        // the catalog grew while the list was open
        assertTrue(p.due(lastVisible = 5, total = 7))
        assertFalse(ListPager().due(lastVisible = -1, total = 0))
    }

    @Test
    fun aListThatReplacesAnotherStartsWithAScreenful() = assertEquals(8, ListPager(start = 8).loaded)
}
