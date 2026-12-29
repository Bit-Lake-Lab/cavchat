package com.bitlakelab.cavchat.feature.workspace

import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.FileOutput
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.chat.nowMs
import com.bitlakelab.cavs.mesh.ToolSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** What the files panel shows: a file, or the list of them ([path] null). */
data class FilesPanel(val path: String?)

/** What a file tool gave back: text for the model, and the file it changed. */
class FileToolResult(val text: String, val title: String, val output: FileOutput? = null)

/**
 * The files of the conversation on screen: its [Workspace], the ones an answer is still writing
 * ([drafts]), and the server that shows its pages.
 */
class ChatFiles(
    private val store: ConversationStore,
    /** The most tokens of context the app counts on here. */
    val maxContext: Int = 8192,
) {
    private var key: Pair<String, String>? = null
    private var workspace: Workspace? = null
    private var server: PreviewServer? = null
    private val serverLock = Mutex()

    private val _files = MutableStateFlow<List<WorkspaceFile>>(emptyList())
    val files: StateFlow<List<WorkspaceFile>> = _files.asStateFlow()

    private val _drafts = MutableStateFlow<List<AnswerPart.File>>(emptyList())
    /** The files of the answer being written, as far as they go. */
    val drafts: StateFlow<List<AnswerPart.File>> = _drafts.asStateFlow()

    private val _panel = MutableStateFlow<FilesPanel?>(null)
    val panel: StateFlow<FilesPanel?> = _panel.asStateFlow()

    private val _problems = MutableStateFlow<List<String>>(emptyList())
    /** What went wrong in the page shown, newest last. */
    val problems: StateFlow<List<String>> = _problems.asStateFlow()

    private val _internet = MutableStateFlow(false)
    /** Whether this conversation's pages may use the internet: off until the user allows it. */
    val internet: StateFlow<Boolean> = _internet.asStateFlow()

    /** Whether the panel has room beside the chat: a new file then opens there by itself. */
    var beside = false

    private val revision = MutableStateFlow(0L)
    private var draftShownAt = 0L
    /** This answer's page has opened by itself: closed since, it stays closed. */
    private var pageOpened = false

    private val site = object : PreviewSite {
        override fun read(path: String): ByteArray? {
            _drafts.value.firstOrNull { it.name.equals(path, ignoreCase = true) }?.let { d ->
                return (if (d.closed || FileKind.of(path) != FileKind.Page) d.content else showable(d.content)).encodeToByteArray()
            }
            return workspace?.bytes(path)
        }
        override val revision: Long get() = this@ChatFiles.revision.value
        override val internet: Boolean get() = _internet.value
        override fun report(message: String) {
            // a page half written always has something missing
            if (_drafts.value.isNotEmpty()) return
            _problems.update { if (message in it) it else (it + message).takeLast(20) }
        }
    }

    /** The conversation on screen is now this one. */
    fun show(taskId: String, conversationId: String) {
        if (key == taskId to conversationId) return
        key = taskId to conversationId
        workspace = Workspace(store.workspaceDir(taskId, conversationId), ::nowMs)
        _files.value = workspace!!.list()
        _drafts.value = emptyList()
        pageOpened = false
        _panel.value = null
        _problems.value = emptyList()
        _internet.value = false
        stopServer()
    }

    private fun workspace(conversationId: String): Workspace? = workspace.takeIf { key?.second == conversationId }

    // --- an answer being written

    /** The answer so far: pages in it are shown at once, about once a second. */
    fun writing(conversationId: String, text: String) {
        if (key?.second != conversationId) return
        val parts = FileBlocks.split(text).filterIsInstance<AnswerPart.File>()
        val before = _drafts.value
        if (parts == before) return
        _drafts.value = parts
        val page = parts.firstOrNull { FileKind.of(it.name) == FileKind.Page }
        if (page != null && beside && !pageOpened) {
            pageOpened = true
            open(page.name)
        }
        val now = nowMs()
        if (parts.count { it.closed } != before.count { it.closed } || now - draftShownAt >= DRAFT_MS) {
            draftShownAt = now
            changed()
        }
    }

    /**
     * The answer is over: its whole files are saved. [failed] gets what could not be. A file cut
     * short is not saved, so it never replaces a good one.
     */
    fun written(conversationId: String, text: String, failed: (String) -> Unit): List<FileOutput> {
        val w = workspace(conversationId) ?: return emptyList()
        val out = FileBlocks.split(text).filterIsInstance<AnswerPart.File>().filter { it.closed && it.content.isNotBlank() }.mapNotNull { p ->
            runCatching { w.write(p.name, p.content) }
                .onFailure { failed("\u201C${p.name}\u201D could not be saved: ${it.message}") }
                .getOrNull()?.let { FileOutput(it.path, it.version) }
        }
        _drafts.value = emptyList()
        if (out.isNotEmpty() || text.contains("```")) changed()
        // a file named only at the end, or a page that came all at once, has not opened yet
        if (beside && _panel.value == null && !pageOpened) out.firstOrNull()?.let { open(it.path) }
        pageOpened = false
        return out
    }

    /** The answer was dropped before its end. */
    fun abandoned() {
        pageOpened = false
        if (_drafts.value.isEmpty()) return
        _drafts.value = emptyList()
        changed()
    }

    private fun changed() {
        _files.value = workspace?.list().orEmpty()
        _problems.value = emptyList()
        revision.update { it + 1 }
    }

    // --- the user's side

    fun open(path: String?) {
        if (_panel.value?.path != path) _problems.value = emptyList()
        _panel.value = FilesPanel(path)
    }

    fun close() { _panel.value = null }

    fun allowInternet(on: Boolean) {
        _internet.value = on
        changed()
    }

    fun source(path: String, version: Int? = null): String? = workspace?.source(path, version)
    fun versions(path: String): List<Int> = workspace?.versions(path).orEmpty()

    /** Where the file is on this device, to save or share it. */
    fun location(path: String): String? = workspace?.location(path)

    fun zip(): String? = workspace?.takeIf { it.list().isNotEmpty() }?.zip("files.zip")

    fun delete(path: String) {
        workspace?.delete(path)
        changed()
        if (_panel.value?.path == path) _panel.value = FilesPanel(null)
    }

    /** Makes [version] the file's newest again. */
    fun restore(path: String, version: Int) {
        val w = workspace ?: return
        w.source(path, version)?.let { w.write(path, it) }
        changed()
    }

    /** A block of an answer with no name, saved because the user asked. */
    fun save(name: String, content: String): WorkspaceFile? =
        workspace?.let { w -> runCatching { w.write(name, content) }.getOrNull() }?.also { changed() }

    /** The page's address in this device's server, started if it is not running. */
    suspend fun preview(path: String): String = serverLock.withLock {
        val s = server ?: PreviewServer.start(site).also { server = it }
        s.url(path)
    }

    /** The addresses the preview may go to. */
    val previewOrigin: String? get() = server?.origin

    /** Phones close an app's sockets while it is away: the next page starts a new server. */
    fun stopServer() {
        server?.stop()
        server = null
    }

    // --- the model's side

    fun hasFiles(conversationId: String): Boolean = workspace(conversationId)?.list()?.isNotEmpty() == true

    /** The tools for the files there are now; none without files. */
    fun tools(conversationId: String): List<ToolSpec> =
        workspace(conversationId)?.list()?.takeIf { it.isNotEmpty() }?.let { l -> WorkspacePrompts.tools(l.map { it.path }) }.orEmpty()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Runs a file tool, or null when [name] is not one. It also takes the tools models believe they have (write_file). */
    fun tool(conversationId: String, name: String, argumentsJson: String): FileToolResult? {
        val writes = name in WRITERS
        if (!writes && name !in WorkspacePrompts.toolNames) return null
        val w = workspace(conversationId) ?: return FileToolResult(error("the chat is closed"), name)
        val args = runCatching { json.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject }.getOrElse {
            return FileToolResult(error("the arguments are not a JSON object"), name)
        }
        fun str(vararg keys: String) = keys.firstNotNullOfOrNull { (args[it] as? JsonPrimitive)?.contentOrNull }
        val path = str("path", "file_name", "filename", "file_path", "file", "name").orEmpty()
        return try {
            when {
                name == "list_files" -> FileToolResult(
                    w.list().joinToString("\n") { "${it.path} (${it.size} bytes)" }.ifEmpty { "There are no files yet." }, "Files",
                )
                name == "read_file" -> {
                    val s = w.source(path) ?: throw WorkspaceException("no file \u201C$path\u201D; the files are: ${w.list().joinToString { it.path }}")
                    val max = maxContext * 3 / 2
                    FileToolResult(if (s.length <= max) s else s.take(max) + "\n[cut: the file has ${s.length} characters]", "Read $path")
                }
                else -> {
                    val f = if (writes) {
                        w.write(path, str("content", "text", "data", "contents", "body") ?: throw WorkspaceException("content is missing"))
                    } else {
                        w.edit(path, str("old_text", "old", "old_string").orEmpty(), str("new_text", "new", "new_string").orEmpty())
                    }
                    changed()
                    FileToolResult("Done: ${f.path} is saved and shown to the user.", if (writes) "Wrote ${f.path}" else "Edited ${f.path}", FileOutput(f.path, f.version))
                }
            }
        } catch (e: WorkspaceException) {
            FileToolResult(error(e.message.orEmpty()), "$name: $path")
        }
    }

    private fun error(message: String) = buildJsonObject { put("error", message) }.toString()

    companion object {
        private const val DRAFT_MS = 1_000L
        private val WRITERS = setOf("write_file", "create_file", "save_file")

        /** A page still being written, without the script it has not finished (half a script is only an error). */
        internal fun showable(html: String): String {
            val open = html.lastIndexOf("<script", ignoreCase = true)
            return if (open >= 0 && html.indexOf("</script", open, ignoreCase = true) < 0) html.substring(0, open) else html
        }

        /**
         * [history] for the model within about [maxChars]: when it is longer, a file written again
         * later is left out of the earlier answers. The newest of each file always stays.
         */
        fun compact(history: List<ChatMessageRecord>, maxChars: Int): List<ChatMessageRecord> {
            if (history.sumOf { it.text.length } <= maxChars) return history
            val seen = mutableSetOf<String>()
            return history.asReversed().map { m ->
                if (m.role != MessageRole.Assistant || m.outputs.isEmpty()) return@map m
                val parts = FileBlocks.split(m.text)
                val old = parts.filterIsInstance<AnswerPart.File>().map { it.name }.filter { it in seen }.toSet()
                seen += m.outputs.map { it.path }
                if (old.isEmpty()) m else m.copy(
                    text = parts.joinToString("\n\n") { p ->
                        when (p) {
                            is AnswerPart.Text -> p.text
                            is AnswerPart.File -> if (p.name in old) "[an earlier version of ${p.name}, written again below]" else fenced(p)
                        }
                    },
                )
            }.asReversed()
        }

        private fun fenced(p: AnswerPart.File): String {
            val mark = if ("```" in p.content) "````" else "```"
            return "$mark${FileBlocks.extension(p.name)} ${p.name}\n${p.content}\n$mark"
        }
    }
}
