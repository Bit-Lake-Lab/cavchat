package com.bitlakelab.cavchat.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.bitlakelab.cavchat.feature.workspace.FileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
actual fun rememberClipboard(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { text ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("CavChat", text))
        }
    }
}

@Composable
actual fun rememberTextSharer(): (String) -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { text ->
            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }
    }
}

/** Android's CreateDocument, with each file's own type. */
private class CreateFile : ActivityResultContract<String, Uri?>() {
    override fun createIntent(context: Context, input: String): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(androidType(input)).putExtra(Intent.EXTRA_TITLE, input)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data?.takeIf { resultCode == android.app.Activity.RESULT_OK }
}

/** A source file is saved as bytes: with a text type some pickers add ".txt" to its name. */
private fun androidType(name: String): String = FileKind.mime(name).let { if (it == "text/plain" && !name.endsWith(".txt")) "application/octet-stream" else it }

@Composable
actual fun rememberFileSaver(): (String, String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // the picker is another activity: which file was asked for outlives this one
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(CreateFile()) { uri ->
        val path = pending
        pending = null
        if (uri != null && path != null) scope.launch(Dispatchers.IO) {
            runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { out -> File(path).inputStream().use { it.copyTo(out) } } }
                .onFailure { withContext(Dispatchers.Main) { Toast.makeText(context, "The file could not be saved.", Toast.LENGTH_LONG).show() } }
        }
    }
    return remember(launcher) {
        { path, name ->
            pending = path
            runCatching { launcher.launch(name) }
        }
    }
}

@Composable
actual fun rememberFileSharer(): ((String, String) -> Unit)? {
    val context = LocalContext.current
    return remember(context) {
        { path, name ->
            runCatching {
                // other apps read a copy in the cache, the only folder the provider gives out
                val dir = File(context.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
                val copy = File(path).copyTo(File(dir, name), overwrite = true)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
                val send = Intent(Intent.ACTION_SEND).setType(FileKind.mime(name)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(name, uri)
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        }
    }
}
