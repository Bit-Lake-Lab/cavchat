package com.bitlakelab.cavchat.feature.chat

import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Platform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

/** Conversations as JSON files: `<data>/conversations/<task>/<id>/conversation.json`, attachments beside it. */
class ConversationStore(platform: Platform) {
    private val root = Files.join(platform.dataDir, "conversations")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private val _changes = MutableStateFlow(0L)
    /** Goes up on every write or delete: the chat history lists again when it moves. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** The conversations open on a screen right now, so the history's actions reach them. */
    val sessions = ChatSessions(this)

    private fun dir(taskId: String, id: String) = Files.join(root, taskId, id)
    private fun file(taskId: String, id: String) = Files.join(dir(taskId, id), "conversation.json")
    private fun changed() = _changes.update { it + 1 }

    fun list(taskId: String): List<ConversationSummary> =
        Files.list(Files.join(root, taskId)).mapNotNull { d -> summary(d) }.sortedByDescending { it.updatedAt }

    /** Every task's conversations (AI Chat, Ask Image, Agent Skills…), newest first. */
    fun listAll(): List<ConversationSummary> =
        Files.list(root).filter { Files.isDirectory(it) }.flatMap { t -> Files.list(t).mapNotNull { d -> summary(d) } }
            .sortedByDescending { it.updatedAt }

    private fun summary(dir: String): ConversationSummary? =
        Files.readText(Files.join(dir, "conversation.json"))?.let { text ->
            runCatching { json.decodeFromString(Conversation.serializer(), text) }.getOrNull()
        }?.takeIf { it.messages.any { m -> m.role == MessageRole.User } }?.summarize()

    fun load(taskId: String, id: String): Conversation? =
        Files.readText(file(taskId, id))?.let { runCatching { json.decodeFromString(Conversation.serializer(), it) }.getOrNull() }

    fun save(c: Conversation) {
        Files.writeText(file(c.taskId, c.id), json.encodeToString(Conversation.serializer(), c))
        changed()
    }

    /** Deletes the conversation and its attachments. */
    fun delete(taskId: String, id: String) {
        Files.delete(dir(taskId, id))
        changed()
    }

    fun clear(taskId: String) {
        Files.delete(Files.join(root, taskId))
        changed()
    }

    /** Renames a conversation on disk; a blank title is ignored. */
    fun rename(taskId: String, id: String, title: String) {
        val t = title.trim().takeIf { it.isNotEmpty() } ?: return
        load(taskId, id)?.let { save(it.copy(title = t)) }
    }

    fun setPinned(taskId: String, id: String, pinned: Boolean) {
        load(taskId, id)?.let { save(it.copy(pinned = pinned)) }
    }

    /** Stores an attachment beside the conversation and returns its path. */
    fun saveAttachment(taskId: String, conversationId: String, name: String, bytes: ByteArray): String {
        val path = Files.join(dir(taskId, conversationId), "media", name)
        Files.writeBytes(path, bytes)
        return path
    }

    /** The folder of the conversation's files ([com.bitlakelab.cavchat.feature.workspace.Workspace]), deleted with it. */
    fun workspaceDir(taskId: String, conversationId: String): String = Files.join(dir(taskId, conversationId), "workspace")

    fun read(path: String): ByteArray? = Files.readBytes(path)
}

/** What the chat history shows of a conversation. */
fun Conversation.summarize(): ConversationSummary = ConversationSummary(
    id = id, taskId = taskId, title = title, updatedAt = updatedAt, messages = messages.size, modelId = modelId,
    pinned = pinned, createdAt = createdAt,
    searchText = buildString {
        append(title.lowercase())
        for (m in messages) {
            if (length > SEARCH_TEXT_MAX) break
            if (m.role == MessageRole.User || m.role == MessageRole.Assistant) append('\n').append(m.text.lowercase())
        }
    }.take(SEARCH_TEXT_MAX),
)

private const val SEARCH_TEXT_MAX = 6000

/** A title from the first user message, like Gallery's chat history. */
fun titleFrom(text: String): String {
    val line = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return "New chat"
    return if (line.length <= 48) line else line.take(47).trimEnd() + "…"
}
