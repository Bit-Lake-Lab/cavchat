package com.bitlakelab.cavchat

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        // The tile (824 of 1024 px, so a 50 px margin here) is white above the star's top tip...
        assertEquals(WHITE, icon.getRGB(256, 60))
        // ...and carries the coloured symbol.
        assertTrue(icon.colouredShare() > 0.01, "the symbol is missing from ${AppIcon.RESOURCE}")
    }

    @Test
    fun theInstallersHaveTheirIcons() {
        // Gradle runs the tests from the module directory.
        for (name in listOf("cavchat.icns", "cavchat.ico", "cavchat-desktop.png")) {
            val file = File("icons/$name")
            assertTrue(file.isFile && file.length() > 0, "icons/$name missing")
        }
    }

    @Test
    fun theIconIsOnWhiteOnEveryPlatform() {
        // iOS rejects an app icon with an alpha channel; Play applies its own mask to a full square;
        // the in-app logo (AppMark) is the same square, clipped by the UI.
        for (path in listOf(
            "../iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png",
            "icons/cavchat-play-store-512.png",
            "src/commonMain/composeResources/drawable/app_icon.png",
        )) {
            val icon = assertNotNull(ImageIO.read(File(path)), "$path missing")
            assertFalse(icon.colorModel.hasAlpha(), "$path must be opaque")
            assertEquals(WHITE, icon.getRGB(0, 0), "$path: the background must be white")
            assertTrue(icon.colouredShare() > 0.01, "the symbol is missing from $path")
        }
        // Android's adaptive icon: the symbol (ic_launcher_foreground) on a white background layer.
        val background = File("src/androidMain/res/drawable/ic_launcher_background.xml").readText()
        assertTrue("android:fillColor=\"#FFFFFFFF\"" in background, "the adaptive icon background must be white")
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()

        /** The share of opaque, strongly saturated pixels: the symbol's violet → blue → cyan. */
        fun BufferedImage.colouredShare(): Double {
            var coloured = 0
            for (y in 0 until height) for (x in 0 until width) {
                val argb = getRGB(x, y)
                if (argb ushr 24 != 0xFF) continue
                val r = argb shr 16 and 0xFF
                val g = argb shr 8 and 0xFF
                val b = argb and 0xFF
                if (maxOf(r, g, b) - minOf(r, g, b) > 128) coloured++
            }
            return coloured.toDouble() / (width * height)
        }
    }
}
