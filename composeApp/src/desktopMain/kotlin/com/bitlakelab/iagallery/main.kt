package com.bitlakelab.iagallery

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.bitlakelab.iagallery.di.initKoin
import com.bitlakelab.iagallery.platform.desktopModule
import com.bitlakelab.iagallery.ui.common.Shortcuts

fun main(args: Array<String>) {
    initKoin(desktopModule, LaunchOptions.parse(args.toList()))
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "IA Gallery",
            state = rememberWindowState(width = 1100.dp, height = 820.dp),
            // ⌘/Ctrl+N, ⌘/Ctrl+K and Esc, wherever the focus is
            onPreviewKeyEvent = Shortcuts::dispatch,
        ) { App() }
    }
}
