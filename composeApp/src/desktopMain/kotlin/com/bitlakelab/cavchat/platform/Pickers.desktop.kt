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
