package com.bitlakelab.cavchat.cavcode.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the iOS browser feeds the engine (DIRECT.md §5.3): only opened records use up the 32. */
class FeedRecordsTest {
    private var t = 0L
    private fun records() = FeedRecords(now = { t }, maxAccepted = 4, maxRejected = 3, rejectedFor = 1_000)

    @Test
    fun recordsTheEngineDoesNotOpenUseUpNoPlace() {
        val r = records()
        // 40 records of other accounts on the network
        repeat(40) { i ->
            assertTrue(r.feeding("other-$i"), "other-$i")
            assertFalse(r.judged("other-$i", found = false))
        }
        // the account's computer still gets in
        assertTrue(r.feeding("mine"))
        r.judged("mine", found = true)
        assertEquals(setOf("mine"), r.held)
    }

    @Test
    fun aRefusedRecordIsNotFedAgainUntilItAgesOut() {
        val r = records()
        r.feeding("other")
        r.judged("other", found = false)
        assertFalse(r.wanted("other"))
        assertFalse(r.feeding("other"))
        t += 1_000
        assertTrue(r.wanted("other"), "another hour may open it")
    }

    @Test
    fun theRejectedSetIsBounded() {
        val r = records()
        listOf("a", "b", "c", "d").forEach { r.feeding(it); r.judged(it, found = false) }
        assertTrue(r.wanted("a"), "the oldest rejection was dropped")
        assertFalse(r.wanted("d"))
    }

    @Test
    fun placesCountWhatIsHeldAndWhatIsBeingJudged() {
        val r = records()
        listOf("1", "2").forEach { r.feeding(it); r.judged(it, found = true) }
        assertTrue(r.feeding("3"))
        assertTrue(r.feeding("4"))
        assertFalse(r.feeding("5"), "two held and two being judged fill the four places")
        assertFalse(r.feeding("3"), "already being judged")
        // a held record is fed again when it changes
        assertTrue(r.feeding("1"))
        r.judged("3", found = false)
        assertTrue(r.feeding("5"))
    }

    @Test
    fun aHeldRecordTheEngineNoLongerOpensOrThatGoesAwayIsLost() {
        val r = records()
        r.feeding("mine")
        r.judged("mine", found = true)
        r.feeding("mine")
        assertTrue(r.judged("mine", found = false), "it was held: the engine is told it went away")
        assertEquals(emptySet(), r.held)

        r.feeding("next")
        r.judged("next", found = true)
        assertTrue(r.lost("next"))
        assertFalse(r.lost("next"))
        assertFalse(r.lost("never-fed"))
    }

    @Test
    fun clearingReturnsWhatTheEngineHeld() {
        val r = records()
        r.feeding("mine")
        r.judged("mine", found = true)
        r.feeding("other")
        r.judged("other", found = false)
        assertEquals(listOf("mine"), r.clear())
        assertTrue(r.wanted("other"))
        assertEquals(emptySet(), r.held)
    }
}
