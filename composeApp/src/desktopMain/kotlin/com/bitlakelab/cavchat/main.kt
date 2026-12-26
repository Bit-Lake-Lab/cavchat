package com.bitlakelab.cavchat

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.bitlakelab.cavchat.di.APP_SCOPE
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.ui.common.Shortcuts
import com.bitlakelab.cavchat.ui.theme.CavChatTheme
import com.bitlakelab.cavchat.update.DesktopUpdater
import com.bitlakelab.cavchat.update.UpdateDialogHost
import kotlinx.coroutines.CoroutineScope
import java.awt.Taskbar
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

fun main(args: Array<String>) {
    // The name macOS shows in the menu bar and the Dock when the app runs from a jar
    // (a packaged app takes it from its bundle); ignored elsewhere. Set before AWT starts.
    System.setProperty("apple.awt.application.name", "CavChat")
    val icon = AppIcon.load()
    AppIcon.showInDock(icon)
    val options = LaunchOptions.parse(args.toList())
    val koin = initKoin(desktopModule, options).koin
    // new versions: checked a little after start-up and then every few hours (installed release builds)
    val updater = DesktopUpdater.create(
        options.values, koin.get<Platform>().dataDir, koin.get<CoroutineScope>(APP_SCOPE), koin.get<PlatformActions>()::openUrl,
    )
    updater.start()
    val settingsRepo = koin.get<SettingsRepository>()
    val windowIcon = icon?.let { BitmapPainter(it.toComposeImageBitmap()) }
    application {
        // an update quits like the window's close button; the helper that installs it waits for this
        // process to end, so it also ends if something still holds it a few seconds later
        updater.quit = {
            Thread({ runCatching { Thread.sleep(8_000) }; Runtime.getRuntime().exit(0) }, "update-exit").apply { isDaemon = true; start() }
            exitApplication()
        }
        Window(
            onCloseRequest = ::exitApplication,
            title = "CavChat",
            // Title bar and taskbar on Windows and Linux; the Dock is set above.
            icon = windowIcon,
            state = rememberWindowState(width = 1100.dp, height = 820.dp),
            // ⌘/Ctrl+N, ⌘/Ctrl+K and Esc, wherever the focus is
            onPreviewKeyEvent = Shortcuts::dispatch,
        ) {
            App()
            // the update dialog, over any screen, in the app's theme
            val settings by settingsRepo.settings.collectAsState()
            CavChatTheme(settings.theme) { UpdateDialogHost(updater) }
        }
    }
}

/**
 * The app's icon at run time. A packaged app also carries it in its bundle
 * (`nativeDistributions` in build.gradle.kts); run from Gradle or a jar, macOS would
 * otherwise show Java's icon in the Dock and Windows and Linux a generic one.
 */
internal object AppIcon {
    const val RESOURCE = "cavchat-icon.png"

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
