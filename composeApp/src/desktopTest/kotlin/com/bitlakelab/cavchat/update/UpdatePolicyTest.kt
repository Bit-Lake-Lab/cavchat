package com.bitlakelab.cavchat.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class UpdatePolicyTest {
    private fun release(version: String) = DesktopRelease("macos", version, "https://x/f", "CavChat-$version.dmg", 1, "a".repeat(64))
    private val now = Instant.parse("2026-12-26T12:00:00Z")

    @Test
    fun releaseBuildsReadOurManifestOnlyWhenInstalled() {
        assertEquals(UpdateManifest.URL, UpdatePolicy.manifestUrl(debug = false, packaged = true, override = null))
        // a release build ignores the launch option
        assertEquals(UpdateManifest.URL, UpdatePolicy.manifestUrl(debug = false, packaged = true, override = "http://127.0.0.1/m"))
        assertNull(UpdatePolicy.manifestUrl(debug = false, packaged = false, override = null))
        assertEquals("https://cavchat-api.bitlakelab.com/v1/downloads", UpdateManifest.URL)
    }

    @Test
    fun debugBuildsReadOnlyATestManifest() {
        assertNull(UpdatePolicy.manifestUrl(debug = true, packaged = true, override = null))
        assertNull(UpdatePolicy.manifestUrl(debug = true, packaged = false, override = ""))
        assertNull(UpdatePolicy.manifestUrl(debug = true, packaged = true, override = "file:///tmp/m.json"))
        assertEquals("http://127.0.0.1:8765/m.json", UpdatePolicy.manifestUrl(debug = true, packaged = false, override = " http://127.0.0.1:8765/m.json "))
    }

    @Test
    fun offersOnlyNewerVersions() {
        assertTrue(UpdatePolicy.shouldOffer("0.1.1", release("0.1.2"), null, now))
        assertFalse(UpdatePolicy.shouldOffer("0.1.1", release("0.1.1"), null, now))
        assertFalse(UpdatePolicy.shouldOffer("0.1.2", release("0.1.1"), null, now))
        assertFalse(UpdatePolicy.shouldOffer("0.1.1", release("garbage"), null, now))
    }

    @Test
    fun laterHidesThatVersionForADay() {
        val later = Dismissal("0.1.2", now)
        assertFalse(UpdatePolicy.shouldOffer("0.1.1", release("0.1.2"), later, now + 6.hours))
        assertFalse(UpdatePolicy.shouldOffer("0.1.1", release("0.1.2"), later, now + 23.hours))
        assertTrue(UpdatePolicy.shouldOffer("0.1.1", release("0.1.2"), later, now + 24.hours))
        // a newer version than the one put off is offered at once; an older one is not
        assertTrue(UpdatePolicy.shouldOffer("0.1.1", release("0.1.3"), later, now + 1.hours))
        assertFalse(UpdatePolicy.shouldOffer("0.1.0", release("0.1.1"), later, now + 1.hours))
    }
}
