package com.bitlakelab.iagallery

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.bitlakelab.iagallery.di.initKoin
import com.bitlakelab.iagallery.platform.desktopModule
import com.bitlakelab.iagallery.ui.common.Shortcuts
import java.awt.Taskbar
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

fun main(args: Array<String>) {
    // The name macOS shows in the menu bar and the Dock when the app runs from a jar
    // (a packaged app takes it from its bundle); ignored elsewhere. Set before AWT starts.
    System.setProperty("apple.awt.application.name", "IA Gallery")
    val icon = AppIcon.load()
    AppIcon.showInDock(icon)
    initKoin(desktopModule, LaunchOptions.parse(args.toList()))
    val windowIcon = icon?.let { BitmapPainter(it.toComposeImageBitmap()) }
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "IA Gallery",
            // Title bar and taskbar on Windows and Linux; the Dock is set above.
            icon = windowIcon,
            state = rememberWindowState(width = 1100.dp, height = 820.dp),
            // ⌘/Ctrl+N, ⌘/Ctrl+K and Esc, wherever the focus is
            onPreviewKeyEvent = Shortcuts::dispatch,
        ) { App() }
    }
}

/**
 * The app's icon at run time. A packaged app also carries it in its bundle
 * (`nativeDistributions` in build.gradle.kts); run from Gradle or a jar, macOS would
 * otherwise show Java's icon in the Dock and Windows and Linux a generic one.
 */
internal object AppIcon {
    const val RESOURCE = "iagallery-icon.png"

    fun load(): BufferedImage? =
        AppIcon::class.java.classLoader.getResourceAsStream(RESOURCE)?.use { ImageIO.read(it) }

    /** The Dock (macOS) or taskbar icon, where the platform lets an app set it. */
    fun showInDock(icon: BufferedImage?) {
        if (icon == null || !Taskbar.isTaskbarSupported()) return
        val taskbar = Taskbar.getTaskbar()
        if (!taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) return
        // Some desktops report support and still refuse: the window icon remains.
        runCatching { taskbar.iconImage = icon }
    }
}
