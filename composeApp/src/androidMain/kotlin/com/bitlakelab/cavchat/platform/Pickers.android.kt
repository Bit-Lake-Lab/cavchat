package com.bitlakelab.cavchat.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File

private const val MAX_EDGE = 2048

@Composable
actual fun rememberFilePicker(kind: PickKind, onPicked: (PickedFile) -> Unit): () -> Unit {
    val context = LocalContext.current
    val callback by rememberUpdatedState(onPicked)
    val handle: (Uri?) -> Unit = { uri -> uri?.let { readUri(context, it, kind) }?.let(callback) }
    return when (kind) {
        PickKind.Image, PickKind.Video -> {
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), handle)
            remember(launcher) {
                {
                    val type = if (kind == PickKind.Image) ActivityResultContracts.PickVisualMedia.ImageOnly
                    else ActivityResultContracts.PickVisualMedia.VideoOnly
                    launcher.launch(PickVisualMediaRequest(type))
                }
            }
        }
        else -> {
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), handle)
            val types = when (kind) {
                PickKind.Audio -> arrayOf("audio/*")
                PickKind.Document -> arrayOf("text/*", "application/pdf", "application/json", "application/octet-stream")
                // source files often come as octet-stream: the app checks the bytes are text
                PickKind.Text -> arrayOf("text/*", "application/json", "application/xml", "application/x-yaml", "application/javascript", "application/x-sh", "application/octet-stream")
                PickKind.Json -> arrayOf("application/json", "text/*", "application/octet-stream")
                PickKind.Zip -> arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                else -> arrayOf("*/*")
            }
            remember(launcher) { { launcher.launch(types) } }
        }
    }
}

@Composable
actual fun rememberCameraCapture(onPicked: (PickedFile) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val callback by rememberUpdatedState(onPicked)
    val pending = remember { mutableStateOf<File?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pending.value
        if (ok && file != null && file.length() > 0) {
            normalizeImage(file.readBytes(), exifFrom = file)?.let { callback(PickedFile(file.name, "image/jpeg", it)) }
        }
        file?.delete()
        pending.value = null
    }
    if (!context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)) return null
    return remember(launcher) {
        {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
            pending.value = file
            launcher.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
        }
    }
}

private fun readUri(context: Context, uri: Uri, kind: PickKind): PickedFile? = runCatching {
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: uri.lastPathSegment ?: "file"
    val mime = resolver.getType(uri) ?: "application/octet-stream"
    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    if (kind == PickKind.Image) {
        val jpeg = normalizeImage(bytes, exifFrom = null) ?: return null
        PickedFile(name.substringBeforeLast('.') + ".jpg", "image/jpeg", jpeg)
    } else {
        PickedFile(name, mime, bytes)
    }
}.getOrNull()

/** Decodes any image Android can read (HEIC included), applies EXIF rotation, caps the size, re-encodes JPEG. */
internal fun normalizeImage(bytes: ByteArray, exifFrom: File?): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= MAX_EDGE || bounds.outHeight / (sample * 2) >= MAX_EDGE) sample *= 2
    var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val exif = runCatching { exifFrom?.let { ExifInterface(it) } ?: ExifInterface(bytes.inputStream()) }.getOrNull()
    val degrees = when (exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(bmp.width, bmp.height))
    if (degrees != 0f || scale < 1f) {
        val m = Matrix().apply { postRotate(degrees); postScale(scale, scale) }
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
    return ByteArrayOutputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 90, out); out.toByteArray() }
}

/** Folders cannot be picked as files on Android: a skill comes as a zip or a SKILL.md there. */
@Composable
actual fun rememberFolderPicker(maxFiles: Int, maxBytes: Long, onPicked: (PickedFolder) -> Unit): (() -> Unit)? = null
