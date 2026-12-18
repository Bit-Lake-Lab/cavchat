package com.bitlakelab.iagallery

import androidx.compose.ui.window.ComposeUIViewController
import com.bitlakelab.iagallery.di.initKoin
import com.bitlakelab.iagallery.platform.iosModule
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIViewController

private var started = false

fun MainViewController(): UIViewController {
    if (!started) {
        // `xcrun simctl launch <device> com.bitlakelab.iagallery --iag-route=task:llm_chat ...`
        val args = NSProcessInfo.processInfo.arguments.map { it.toString() }
        initKoin(iosModule, LaunchOptions.parse(args))
        started = true
    }
    return ComposeUIViewController { App() }
}
