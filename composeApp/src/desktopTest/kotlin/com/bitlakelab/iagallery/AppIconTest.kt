package com.bitlakelab.iagallery

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppIconTest {
    @Test
    fun theRunTimeIconIsOnTheClasspath() {
        val icon = assertNotNull(AppIcon.load(), "${AppIcon.RESOURCE} missing from desktop resources")
        assertEquals(512, icon.width)
        assertEquals(512, icon.height)
        // A rounded tile: the corners are transparent, the centre is not.
        assertEquals(0, icon.getRGB(0, 0) ushr 24)
        assertEquals(0xFF, icon.getRGB(256, 256) ushr 24)
    }

    @Test
    fun theInstallersHaveTheirIcons() {
        // Gradle runs the tests from the module directory.
        for (name in listOf("iagallery.icns", "iagallery.ico", "iagallery-desktop.png")) {
            val file = File("icons/$name")
            assertTrue(file.isFile && file.length() > 0, "icons/$name missing")
        }
    }
}
