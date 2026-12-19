package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files as NioFiles

@Composable
actual fun rememberFilePicker(kind: PickKind, onPicked: (PickedFile) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onPicked)
    return remember(kind) {
        {
            val extensions = when (kind) {
                PickKind.Image -> setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "bmp")
                PickKind.Video -> setOf("mp4", "mov", "m4v", "webm", "mkv")
                PickKind.Audio -> setOf("wav", "mp3", "m4a", "aac", "flac", "ogg")
                PickKind.Document -> setOf("txt", "md", "pdf", "json", "csv", "html")
                PickKind.Text -> TEXT_EXTENSIONS
                PickKind.Json -> setOf("json")
                PickKind.Zip -> setOf("zip", "skill")
                PickKind.Any -> emptySet()
            }
            val dialog = FileDialog(null as Frame?, "Choose a file", FileDialog.LOAD).apply {
                if (extensions.isNotEmpty()) setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in extensions }
                isVisible = true
            }
            val name = dialog.file
            if (name != null) {
                val file = File(dialog.directory, name)
                val mime = runCatching { NioFiles.probeContentType(file.toPath()) }.getOrNull() ?: guessMime(file.extension)
                val bytes = file.readBytes()
                val picked = if (kind == PickKind.Image) DesktopImages.normalize(bytes)?.let { PickedFile(file.nameWithoutExtension + ".png", "image/png", it) }
                else PickedFile(file.name, mime, bytes)
                picked?.let(callback)
            }
        }
    }
}

@Composable
actual fun rememberCameraCapture(onPicked: (PickedFile) -> Unit): (() -> Unit)? = null

@Composable
actual fun rememberFolderPicker(maxFiles: Int, maxBytes: Long, onPicked: (PickedFolder) -> Unit): (() -> Unit)? {
    val callback by rememberUpdatedState(onPicked)
    return remember(maxFiles, maxBytes) {
        {
            pickFolder()?.let { dir -> readFolder(dir, maxFiles, maxBytes)?.let(callback) }
        }
    }
}

/** The system's folder chooser: the native one on macOS, Swing's elsewhere. */
private fun pickFolder(): File? {
    if (System.getProperty("os.name").orEmpty().startsWith("Mac")) {
        val key = "apple.awt.fileDialogForDirectories"
        val before = System.getProperty(key)
        System.setProperty(key, "true")
        try {
            val dialog = FileDialog(null as Frame?, "Choose a skill folder", FileDialog.LOAD).apply { isVisible = true }
            return dialog.file?.let { File(dialog.directory, it) }?.takeIf { it.isDirectory }
        } finally {
            if (before == null) System.clearProperty(key) else System.setProperty(key, before)
        }
    }
    val chooser = javax.swing.JFileChooser().apply {
        fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
        dialogTitle = "Choose a skill folder"
    }
    return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

/** [dir]'s files by relative path, hidden ones left out; null past [maxFiles] or [maxBytes]. */
internal fun readFolder(dir: File, maxFiles: Int, maxBytes: Long): PickedFolder? {
    val files = LinkedHashMap<String, ByteArray>()
    var total = 0L
    val ok = dir.walkTopDown().onEnter { it == dir || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }.all { f ->
        total += f.length()
        if (files.size >= maxFiles || total > maxBytes) return@all false
        files[f.relativeTo(dir).invariantSeparatorsPath] = f.readBytes()
        true
    }
    return if (ok) PickedFolder(dir.name, files) else null
}

internal fun guessMime(ext: String): String = when (ext.lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "wav" -> "audio/wav"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "json" -> "application/json"
    "txt", "md" -> "text/plain"
    "pdf" -> "application/pdf"
    "mp4", "m4v" -> "video/mp4"
    "mov" -> "video/quicktime"
    else -> "application/octet-stream"
}

/** Text and source files a chat message can carry as text. */
internal val TEXT_EXTENSIONS = setOf(
    "txt", "md", "markdown", "csv", "tsv", "json", "jsonl", "xml", "html", "htm", "css", "yaml", "yml", "toml", "ini", "log",
    "kt", "kts", "java", "py", "js", "mjs", "ts", "tsx", "jsx", "swift", "go", "rs", "c", "h", "cpp", "hpp", "cs", "rb",
    "php", "sh", "zsh", "bash", "sql", "gradle", "properties", "tex", "srt", "vtt",
)
