package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.nio.file.StandardCopyOption
import java.nio.file.Files as NioFiles

@Composable
actual fun rememberClipboard(): (String) -> Unit = remember {
    { text -> runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }
}

/** The desktop has no share sheet: the text goes to the clipboard. */
@Composable
actual fun rememberTextSharer(): (String) -> Boolean = remember {
    { text -> runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }; false }
}

@Composable
actual fun rememberFileSaver(): (String, String) -> Unit = remember {
    { path, name ->
        val dialog = FileDialog(null as Frame?, "Save the file", FileDialog.SAVE).apply {
            file = name
            isVisible = true
        }
        val picked = dialog.file
        if (picked != null) {
            // Windows' dialog lets the extension be deleted: without it nothing opens the file
            val extension = name.substringAfterLast('.', "")
            val chosen = if ('.' in picked || extension.isEmpty()) picked else "$picked.$extension"
            runCatching { NioFiles.copy(File(path).toPath(), File(dialog.directory, chosen).toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
    }
}

@Composable
actual fun rememberFileSharer(): ((String, String) -> Unit)? = null
