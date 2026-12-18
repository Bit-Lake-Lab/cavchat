package com.bitlakelab.iagallery.feature.chat

import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.Platform
import kotlinx.serialization.json.Json

/** Conversations as JSON files: `<data>/conversations/<task>/<id>/conversation.json`, attachments beside it. */
class ConversationStore(platform: Platform) {
    private val root = Files.join(platform.dataDir, "conversations")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private fun dir(taskId: String, id: String) = Files.join(root, taskId, id)
    private fun file(taskId: String, id: String) = Files.join(dir(taskId, id), "conversation.json")

    fun list(taskId: String): List<ConversationSummary> =
        Files.list(Files.join(root, taskId)).mapNotNull { d ->
            Files.readText(Files.join(d, "conversation.json"))?.let { text ->
                runCatching { json.decodeFromString(Conversation.serializer(), text) }.getOrNull()
            }?.takeIf { it.messages.any { m -> m.role == MessageRole.User } }?.let {
                ConversationSummary(it.id, it.taskId, it.title, it.updatedAt, it.messages.size, it.modelId)
            }
        }.sortedByDescending { it.updatedAt }

    fun load(taskId: String, id: String): Conversation? =
        Files.readText(file(taskId, id))?.let { runCatching { json.decodeFromString(Conversation.serializer(), it) }.getOrNull() }

    fun save(c: Conversation) {
        Files.writeText(file(c.taskId, c.id), json.encodeToString(Conversation.serializer(), c))
    }

    fun delete(taskId: String, id: String) = Files.delete(dir(taskId, id))

    fun clear(taskId: String) = Files.delete(Files.join(root, taskId))

    /** Stores an attachment beside the conversation and returns its path. */
    fun saveAttachment(taskId: String, conversationId: String, name: String, bytes: ByteArray): String {
        val path = Files.join(dir(taskId, conversationId), "media", name)
        Files.writeBytes(path, bytes)
        return path
    }

    fun read(path: String): ByteArray? = Files.readBytes(path)
}

/** A title from the first user message, like Gallery's chat history. */
fun titleFrom(text: String): String {
    val line = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return "New chat"
    return if (line.length <= 48) line else line.take(47).trimEnd() + "…"
}
