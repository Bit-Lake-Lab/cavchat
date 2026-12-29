package com.bitlakelab.cavchat.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.workspace.AnswerPart
import com.bitlakelab.cavchat.feature.workspace.Calculator
import com.bitlakelab.cavchat.feature.workspace.ChatFiles
import com.bitlakelab.cavchat.feature.workspace.FileBlocks
import com.bitlakelab.cavchat.feature.workspace.FileKind
import com.bitlakelab.cavchat.feature.workspace.Formula
import com.bitlakelab.cavchat.feature.workspace.Pdf
import com.bitlakelab.cavchat.feature.workspace.Pptx
import com.bitlakelab.cavchat.feature.workspace.SheetText
import com.bitlakelab.cavchat.feature.workspace.WorkspaceFile
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.platform.WebPage
import com.bitlakelab.cavchat.platform.inlineWebViews
import com.bitlakelab.cavchat.platform.rememberClipboard
import com.bitlakelab.cavchat.platform.rememberFileSaver
import com.bitlakelab.cavchat.platform.rememberFileSharer
import com.bitlakelab.cavchat.ui.markdown.BlockActions
import com.bitlakelab.cavchat.ui.markdown.LocalBlockActions
import com.bitlakelab.cavchat.ui.markdown.MarkdownBlocks
import com.bitlakelab.cavchat.ui.markdown.MarkdownInline
import com.bitlakelab.cavchat.ui.markdown.MarkdownView
import com.bitlakelab.cavchat.ui.theme.CodeStyle
import kotlinx.coroutines.launch

/** From this width of the chat's own area the panel sits beside the messages; under it, over them. */
private val PanelBesideMinWidth = 760.dp

/** The files of the answers, for the message list. */
@Stable
class FileActions(
    val files: List<WorkspaceFile>,
    /** An answer with a file is being written. */
    val writing: Boolean,
    val open: (String) -> Unit,
    val save: (String) -> Unit,
    val blocks: BlockActions,
)

@Composable
fun rememberFileActions(files: ChatFiles): FileActions {
    val list by files.files.collectAsStateWithLifecycle()
    val drafts by files.drafts.collectAsStateWithLifecycle()
    val saver = rememberFileSaver()
    val blocks = remember(files) {
        fun free(base: String, extension: String): String {
            val used = files.files.value.map { it.path }
            return generateSequence(1) { it + 1 }.map { if (it == 1) "$base.$extension" else "$base-$it.$extension" }.first { it !in used }
        }
        BlockActions(
            onCode = { language, code ->
                val x = codeExtension(language, code)
                files.save(free(if (x == "html") "index" else "code", x), code)?.let { files.open(it.path) }
            },
            runs = { language, code -> codeExtension(language, code) in setOf("html", "svg") },
            onTable = { t ->
                files.save(free("table", "xlsx"), (listOf(t.header) + t.rows).joinToString("\n") { row ->
                    row.joinToString(",") { "\"" + MarkdownInline.plain(it).replace("\"", "\"\"") + "\"" }
                })?.let { files.open(it.path) }
            },
        )
    }
    val writing = drafts.isNotEmpty()
    return remember(list, writing, saver) {
        FileActions(list, writing, open = files::open, save = { p -> files.location(p)?.let { saver(it, p.substringAfterLast('/')) } }, blocks)
    }
}

/** The extension of a code block's [language]. */
internal fun codeExtension(language: String, code: String): String {
    val l = language.lowercase()
    val start = code.trimStart()
    return when {
        l == "html" || (l.isEmpty() && (start.startsWith("<!doctype html", true) || start.startsWith("<html", true))) -> "html"
        l == "svg" || ((l == "xml" || l.isEmpty()) && start.startsWith("<svg")) -> "svg"
        else -> mapOf(
            "python" to "py", "javascript" to "js", "typescript" to "ts", "kotlin" to "kt", "markdown" to "md", "bash" to "sh", "shell" to "sh", "rust" to "rs",
            "ruby" to "rb", "csharp" to "cs", "c#" to "cs", "c++" to "cpp", "golang" to "go", "yaml" to "yml", "powershell" to "ps1", "perl" to "pl", "text" to "txt", "plaintext" to "txt",
        )[l] ?: l.takeIf { it in FileKind.known && !FileKind.of("a.$it").built } ?: "txt"
    }
}

/** An answer with files in it: its text, and a card where each file is. */
@Composable
internal fun AnswerWithFiles(m: ChatMessageRecord, streaming: Boolean, actions: FileActions) {
    val parts = remember(m.text) { FileBlocks.split(m.text) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        parts.forEachIndexed { i, p ->
            key(i) {
                when (p) {
                    is AnswerPart.Text -> SelectionContainer {
                        CompositionLocalProvider(LocalBlockActions provides actions.blocks.takeIf { !streaming }) {
                            MarkdownView(p.text, Modifier.fillMaxWidth(), streaming = streaming && i == parts.lastIndex)
                        }
                    }
                    is AnswerPart.File -> {
                        val made = m.outputs.firstOrNull { it.path.equals(FileBlocks.clean(p.name) ?: p.name, ignoreCase = true) }
                        FileCard(
                            name = made?.path ?: p.name,
                            detail = when {
                                streaming && !p.closed -> "Writing… ${p.content.count { it == '\n' } + 1} lines"
                                made == null && !streaming -> if (p.closed) "Not saved" else "Not finished"
                                else -> describe(p.name, actions.files.firstOrNull { it.path == made?.path }, made?.version)
                            },
                            working = streaming && !p.closed,
                            // a page can be watched while it is written
                            onOpen = if (made != null || streaming) ({ actions.open(made?.path ?: p.name) }) else null,
                            onSave = if (made != null && actions.files.any { it.path == made.path }) ({ actions.save(made.path) }) else null,
                        )
                        if (made == null && !streaming && p.content.isNotBlank()) {
                            MarkdownView("````${FileBlocks.extension(p.name)}\n${p.content}\n````", Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

/** A tool that changed a file: what it did, and the file. */
@Composable
internal fun FileToolMessage(m: ChatMessageRecord, actions: FileActions) {
    val out = m.outputs.first()
    FileCard(
        name = out.path,
        detail = (m.card?.title?.substringBefore(' ') ?: "Changed") + " · " + describe(out.path, actions.files.firstOrNull { it.path == out.path }, out.version),
        working = false,
        onOpen = { actions.open(out.path) },
        onSave = if (actions.files.any { it.path == out.path }) ({ actions.save(out.path) }) else null,
    )
}

private fun describe(path: String, f: WorkspaceFile?, version: Int?): String = listOfNotNull(
    typeName(path),
    f?.let { size(it.size) },
    version?.takeIf { it > 1 }?.let { "version $it" },
    if (f == null && version != null) "deleted" else null,
).joinToString(" · ")

internal fun size(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes bytes"
    bytes < 1_000_000 -> "${oneDecimal(bytes / 1e3)} KB"
    else -> "${oneDecimal(bytes / 1e6)} MB"
}

private fun typeName(path: String): String = when (FileKind.of(path)) {
    FileKind.Page -> "Web page"
    FileKind.Image -> "Image"
    FileKind.Sheet -> "Excel spreadsheet"
    FileKind.Table -> "Table"
    FileKind.Document -> if (path.endsWith("pdf", true)) "PDF" else "Word document"
    FileKind.Slides -> "PowerPoint presentation"
    FileKind.Markdown -> "Markdown"
    FileKind.Text -> FileBlocks.extension(path).uppercase()
}

private fun icon(path: String): ImageVector = when (FileKind.of(path)) {
    FileKind.Page -> Icons.Outlined.Language
    FileKind.Image -> Icons.Outlined.Image
    FileKind.Sheet, FileKind.Table -> Icons.Outlined.TableChart
    FileKind.Slides -> Icons.Outlined.Slideshow
    FileKind.Document, FileKind.Markdown -> Icons.Outlined.Description
    FileKind.Text -> Icons.Outlined.Code
}

@Composable
private fun FileCard(name: String, detail: String, working: Boolean, onOpen: (() -> Unit)?, onSave: (() -> Unit)?) {
    Surface(
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = { onOpen?.invoke() }, enabled = onOpen != null, modifier = Modifier.fillMaxWidth().testTag("file-card"),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(icon(name), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onSave != null) IconButton(onClick = onSave, modifier = Modifier.testTag("file-save")) { Icon(Icons.Outlined.Download, "Download $name", Modifier.size(20.dp)) }
        }
    }
}

/** In the top bar, once the chat has files. */
@Composable
fun FilesButton(files: ChatFiles) {
    val list by files.files.collectAsStateWithLifecycle()
    val panel by files.panel.collectAsStateWithLifecycle()
    if (list.isEmpty()) return
    IconButton(onClick = { if (panel == null) files.open(null) else files.close() }, modifier = Modifier.testTag("files-button")) {
        BadgedBox(badge = { Badge(containerColor = MaterialTheme.colorScheme.secondaryContainer) { Text("${list.size}") } }) { Icon(Icons.Outlined.FolderOpen, "Files of this chat") }
    }
}

/** The chat, with the files panel beside it on a wide window and over it on a narrow one. */
@Composable
fun WithFilesPanel(vm: ChatViewModel, busy: Boolean, chat: @Composable () -> Unit) {
    val files = vm.files ?: return chat()
    val panel by files.panel.collectAsStateWithLifecycle()
    val drafts by files.drafts.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val beside = maxWidth >= PanelBesideMinWidth
        SideEffect { files.beside = beside }
        // a page being written opens by itself, once, where there is room for it
        val page = drafts.firstOrNull { FileKind.of(it.name) == FileKind.Page }?.name
        LaunchedEffect(page, beside) { if (page != null && beside) files.open(page) }
        val ask: (String) -> Unit = { t -> vm.send(t); if (!beside) files.close() }
        val open = panel
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(if (open != null && beside) 0.46f else 1f).fillMaxHeight()) { chat() }
            if (open != null && beside) {
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(0.54f).fillMaxHeight()) { FilesPanelView(files, open.path, busy, ask) }
            }
        }
        if (open != null && !beside) {
            Dialog(onDismissRequest = files::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { FilesPanelView(files, open.path, busy, ask) } }
            }
        }
    }
}

@Composable
internal fun FilesPanelView(files: ChatFiles, path: String?, busy: Boolean, onAsk: (String) -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).testTag("files-panel")) {
        if (path == null) FileList(files) else key(path) { FileView(files, path, busy, onAsk) }
    }
}

@Composable
private fun PanelBar(title: String, onBack: (() -> Unit)?, onClose: () -> Unit, actions: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.testTag("files-all")) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "All files", Modifier.size(20.dp)) } else Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
        actions()
        IconButton(onClick = onClose, modifier = Modifier.testTag("files-close")) { Icon(Icons.Outlined.Close, "Close", Modifier.size(20.dp)) }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun FileList(files: ChatFiles) {
    val list by files.files.collectAsStateWithLifecycle()
    val saver = rememberFileSaver()
    PanelBar("Files", onBack = null, onClose = files::close) {
        if (list.size > 1) TextButton(onClick = { files.zip()?.let { saver(it, "files.zip") } }, modifier = Modifier.testTag("files-zip")) { Text("Download all") }
    }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(list.sortedByDescending { it.updatedAt }, key = { it.path }) { f ->
            FileCard(f.path, describe(f.path, f, f.version), working = false, onOpen = { files.open(f.path) }, onSave = { files.location(f.path)?.let { saver(it, f.name) } })
        }
    }
}

@Composable
private fun ColumnScope.FileView(files: ChatFiles, path: String, busy: Boolean, onAsk: (String) -> Unit) {
    val list by files.files.collectAsStateWithLifecycle()
    val drafts by files.drafts.collectAsStateWithLifecycle()
    val internet by files.internet.collectAsStateWithLifecycle()
    val problems by files.problems.collectAsStateWithLifecycle()
    val actions = org.koin.compose.koinInject<PlatformActions>()
    val scope = rememberCoroutineScope()
    val saver = rememberFileSaver()
    val sharer = rememberFileSharer()
    val copy = rememberClipboard()
    val kind = FileKind.of(path)
    val file = list.firstOrNull { it.path == path }
    val draft = drafts.firstOrNull { it.name.equals(path, ignoreCase = true) }
    val source = draft?.content ?: remember(file) { files.source(path) }.orEmpty()
    val runs = kind == FileKind.Page || kind == FileKind.Image
    var code by remember { mutableStateOf(kind == FileKind.Text) }
    var reload by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var versions by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    PanelBar(path, onBack = if (list.size > 1) ({ files.open(null) }) else null, onClose = files::close) {
        if (kind != FileKind.Text) {
            FilterChip(selected = code, onClick = { code = !code }, label = { Text("Code") }, modifier = Modifier.padding(horizontal = 4.dp).testTag("file-code"))
        }
        if (file != null) {
            IconButton(onClick = { files.location(path)?.let { saver(it, file.name) } }, modifier = Modifier.testTag("panel-save")) { Icon(Icons.Outlined.Download, "Download", Modifier.size(20.dp)) }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("file-menu")) { Icon(Icons.Outlined.MoreVert, "More", Modifier.size(20.dp)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (runs) {
                        DropdownMenuItem(text = { Text("Reload") }, leadingIcon = { Icon(Icons.Outlined.Refresh, null) }, onClick = { menu = false; reload++ })
                        DropdownMenuItem(
                            text = { Text("Open in the browser") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                            onClick = { menu = false; scope.launch { runCatching { actions.openUrl(files.preview(path)) } } },
                        )
                        DropdownMenuItem(
                            text = { Text(if (internet) "Block the internet" else "Allow the internet") }, leadingIcon = { Icon(Icons.Outlined.Language, null) },
                            onClick = { menu = false; files.allowInternet(!internet); reload++ }, modifier = Modifier.testTag("file-internet"),
                        )
                    }
                    if (sharer != null) {
                        DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Outlined.Share, null) }, onClick = { menu = false; files.location(path)?.let { sharer(it, file.name) } })
                    }
                    DropdownMenuItem(text = { Text("Copy its text") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = { menu = false; copy(source) })
                    if (file.version > 1) {
                        DropdownMenuItem(text = { Text("Versions") }, leadingIcon = { Icon(Icons.Outlined.History, null) }, onClick = { menu = false; versions = true }, modifier = Modifier.testTag("file-versions"))
                    }
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; confirmDelete = true },
                    )
                }
            }
        }
    }
    // the system draws its web view over the app's own menus: it steps aside while one is open
    val covered = menu || versions || confirmDelete
    Box(Modifier.fillMaxWidth().weight(1f)) {
        when {
            file == null && draft == null -> Hint("This file is no longer here.")
            code -> CodeText(source)
            runs -> PagePreview(files, path, reload, covered)
            kind == FileKind.Sheet || kind == FileKind.Table -> SheetView(source)
            kind == FileKind.Slides -> SlidesView(source)
            else -> DocumentView(path, source)
        }
    }
    if (runs && problems.isNotEmpty() && draft == null) ProblemStrip(path, problems, busy, onAllow = { files.allowInternet(true); reload++ }, onAsk)

    if (versions && file != null) {
        AlertDialog(
            onDismissRequest = { versions = false },
            title = { Text("Versions of ${file.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    files.versions(path).asReversed().forEach { v ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Version $v", Modifier.weight(1f), fontWeight = if (v == file.version) FontWeight.SemiBold else null)
                            if (v != file.version) TextButton(onClick = { files.restore(path, v); versions = false }) { Text("Restore") } else Text("Now", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { versions = false }) { Text("Close") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete $path?") },
            text = { Text("The file and its versions are removed from this chat.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; files.delete(path) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PagePreview(files: ChatFiles, path: String, reload: Int, covered: Boolean) {
    val actions = org.koin.compose.koinInject<PlatformActions>()
    val scope = rememberCoroutineScope()
    var resumed by remember { mutableIntStateOf(0) }
    if (!inlineWebViews) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("The page opens in your browser and follows the changes there.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            FilledTonalButton(onClick = { scope.launch { runCatching { actions.openUrl(files.preview(path)) } } }, modifier = Modifier.testTag("open-browser")) { Text("Open the page") }
        }
        return
    }
    // back from another app: a phone may have closed the server's socket
    var paused by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { paused = com.bitlakelab.cavchat.ui.common.touchFirst }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { if (paused) { paused = false; files.stopServer(); resumed++ } }
    val url by produceState<Result<String>?>(null, path, resumed) { value = runCatching { files.preview(path) } }
    val u = url
    when {
        u == null -> Unit
        u.isFailure -> Hint("The preview could not start: ${u.exceptionOrNull()?.message}")
        !covered -> key(reload, u) { WebPage(u.getOrThrow(), Modifier.fillMaxSize().testTag("page-preview"), stayOn = files.previewOrigin) }
    }
}

@Composable
private fun ProblemStrip(path: String, problems: List<String>, busy: Boolean, onAllow: () -> Unit, onAsk: (String) -> Unit) {
    val wants = problems.filter { it.startsWith(INTERNET) }.map { it.removePrefix(INTERNET) }
    val errors = problems.filterNot { it.startsWith(INTERNET) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().testTag("page-problems")) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (wants.isNotEmpty()) "The page wants something from the internet: ${wants.first()}" else "The page has an error: ${errors.last()}",
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (wants.isNotEmpty()) TextButton(onClick = onAllow, modifier = Modifier.testTag("allow-internet")) { Text("Allow") }
            TextButton(
                onClick = {
                    onAsk(
                        if (wants.isNotEmpty()) "$path uses things from the internet, which it does not have: ${wants.take(5).joinToString()}. Make it work without them."
                        else "$path has this error: ${errors.takeLast(5).joinToString("; ")}. Fix it.",
                    )
                },
                enabled = !busy, modifier = Modifier.testTag("ask-fix"),
            ) { Text("Ask to fix") }
        }
    }
}

private const val INTERNET = "internet: "

@Composable
private fun Hint(text: String) = Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun CodeText(source: String) {
    val lines = remember(source) { source.split('\n') }
    SelectionContainer {
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.fillMaxHeight().width(1600.dp).padding(horizontal = 14.dp).testTag("file-text")) {
                items(lines.size) { Text(lines[it].ifEmpty { " " }, style = CodeStyle.copy(color = MaterialTheme.colorScheme.onSurface), softWrap = false, maxLines = 1) }
            }
        }
    }
}

/** A Word document or a PDF, as the Markdown it is made from. */
@Composable
private fun DocumentView(path: String, source: String) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (path.endsWith(".pdf", ignoreCase = true) && remember(source) { Pdf.unsupported(source) }) {
            Text(
                "The PDF can only hold the letters of Western European languages: the others show as \u201C?\u201D. Ask for a Word document (.docx) instead.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pdf-letters"),
            )
        }
        SelectionContainer { MarkdownView(source, Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun SlidesView(source: String) {
    val slides = remember(source) { Pptx.slides(source) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Spacer(Modifier.height(4.dp)) }
        items(slides.size) { i ->
            Surface(shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("slide")) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (slides[i].title.isNotEmpty()) MarkdownView("## " + slides[i].title)
                    MarkdownBlocks(slides[i].blocks)
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

/** A workbook's sheets as grids, with the formulas' results. */
@Composable
private fun SheetView(source: String) {
    val book = remember(source) { SheetText.parse(source) }
    val calc = remember(book) { Calculator(book) }
    var tab by remember { mutableIntStateOf(0) }
    val index = tab.coerceIn(0, book.sheets.lastIndex)
    val sheet = book.sheets[index]
    val colors = MaterialTheme.colorScheme
    val shown = remember(sheet) { sheet.rows.take(MAX_ROWS).indices.map { r -> (0 until sheet.columns).map { c -> SheetText.shown(book, calc, index, r, c) } } }
    val widths = remember(shown) { (0 until sheet.columns).map { c -> ((shown.maxOfOrNull { it[c].length } ?: 0) * 8 + 26).coerceIn(64, 320).dp } }
    Column(Modifier.fillMaxSize()) {
        if (book.sheets.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                book.sheets.forEachIndexed { i, s -> FilterChip(selected = i == index, onClick = { tab = i }, label = { Text(s.name) }, modifier = Modifier.testTag("sheet-tab")) }
            }
        }
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.fillMaxHeight().width(widths.fold(44.dp) { a, b -> a + b }).testTag("sheet-grid")) {
                item {
                    Row(Modifier.background(colors.surfaceContainer)) {
                        GridCell("", 44.dp, muted = true)
                        widths.forEachIndexed { c, w -> GridCell(Formula.column(c), w, muted = true) }
                    }
                }
                items(shown.size) { r ->
                    Row(Modifier.background(if (r == 0 && sheet.hasHeader) colors.surfaceContainerLow else colors.surface)) {
                        GridCell("${r + 1}", 44.dp, muted = true)
                        shown[r].forEachIndexed { c, v -> GridCell(v, widths[c], bold = r == 0 && sheet.hasHeader) }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                }
                if (sheet.rows.size > MAX_ROWS) item { Text("The first $MAX_ROWS rows of ${sheet.rows.size}.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp)) }
            }
        }
    }
}

private const val MAX_ROWS = 2_000

@Composable
private fun GridCell(text: String, width: androidx.compose.ui.unit.Dp, bold: Boolean = false, muted: Boolean = false) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.SemiBold else null,
        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(width).padding(horizontal = 10.dp, vertical = 7.dp),
    )
}
