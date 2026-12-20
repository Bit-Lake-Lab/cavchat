package com.bitlakelab.cavchat.tools

import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** The system's file and folder choosers, for the tools (blocking: call them from the UI thread). */
object DesktopDialogs {
    private val mac = System.getProperty("os.name").orEmpty().startsWith("Mac")

    fun chooseFile(title: String, extensions: Set<String> = emptySet()): File? {
        if (!mac) {
            val chooser = javax.swing.JFileChooser().apply {
                dialogTitle = title
                if (extensions.isNotEmpty()) {
                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter(extensions.joinToString(", ") { ".$it" }, *extensions.toTypedArray())
                }
            }
            return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        }
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply {
            if (extensions.isNotEmpty()) setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in extensions }
            isVisible = true
        }
        return dialog.file?.let { File(dialog.directory, it) }
    }

    /** The native chooser on macOS, Swing's elsewhere; [start] is where it opens. */
    fun chooseFolder(title: String, start: File? = null): File? {
        val from = generateSequence(start) { it.parentFile }.firstOrNull { it.isDirectory }
        if (mac) {
            val key = "apple.awt.fileDialogForDirectories"
            val before = System.getProperty(key)
            System.setProperty(key, "true")
            try {
                val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply {
                    from?.let { directory = it.path }
                    isVisible = true
                }
                return dialog.file?.let { File(dialog.directory, it) }?.takeIf { it.isDirectory }
            } finally {
                if (before == null) System.clearProperty(key) else System.setProperty(key, before)
            }
        }
        val chooser = javax.swing.JFileChooser(from).apply {
            fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
            dialogTitle = title
        }
        return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }
}
