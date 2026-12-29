package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIDocumentPickerViewController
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

/** A copy of the file under its own name: the sheet and the picker take the name from the file. */
private fun named(path: String, name: String): NSURL? {
    val dir = Files.join(NSTemporaryDirectory(), "shared")
    runCatching { Files.delete(dir) }
    val copy = Files.join(dir, name)
    return Files.readBytes(path)?.let { Files.writeBytes(copy, it); NSURL.fileURLWithPath(copy) }
}

@Composable
actual fun rememberFileSaver(): (String, String) -> Unit = remember {
    { path, name ->
        named(path, name)?.let { IosPresenter.present(UIDocumentPickerViewController(forExportingURLs = listOf(it), asCopy = true)) }
    }
}

@Composable
actual fun rememberFileSharer(): ((String, String) -> Unit)? = remember {
    { path, name ->
        named(path, name)?.let { IosPresenter.present(UIActivityViewController(activityItems = listOf(it), applicationActivities = null)) }
    }
}
