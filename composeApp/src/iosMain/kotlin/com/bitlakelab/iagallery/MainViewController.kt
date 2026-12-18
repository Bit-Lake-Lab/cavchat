package com.bitlakelab.iagallery

import androidx.compose.ui.window.ComposeUIViewController
import com.bitlakelab.iagallery.di.initKoin
import com.bitlakelab.iagallery.platform.iosModule
import platform.UIKit.UIViewController

private var started = false

fun MainViewController(): UIViewController {
    if (!started) {
        initKoin(iosModule)
        started = true
    }
    return ComposeUIViewController { App() }
}
