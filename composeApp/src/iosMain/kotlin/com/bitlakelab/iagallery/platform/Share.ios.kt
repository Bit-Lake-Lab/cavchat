package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIPasteboard

@Composable
actual fun rememberClipboard(): (String) -> Unit = remember {
    { text -> UIPasteboard.generalPasteboard.string = text }
}

@Composable
actual fun rememberTextSharer(): (String) -> Boolean = remember {
    { text ->
        IosPresenter.present(UIActivityViewController(activityItems = listOf(text), applicationActivities = null))
        true
    }
}
