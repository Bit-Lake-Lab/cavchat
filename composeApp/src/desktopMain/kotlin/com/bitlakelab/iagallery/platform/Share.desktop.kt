package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@Composable
actual fun rememberClipboard(): (String) -> Unit = remember {
    { text -> runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }
}

/** The desktop has no share sheet: the text goes to the clipboard. */
@Composable
actual fun rememberTextSharer(): (String) -> Boolean = remember {
    { text -> runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }; false }
}
