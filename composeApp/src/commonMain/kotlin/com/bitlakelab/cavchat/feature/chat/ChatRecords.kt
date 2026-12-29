package com.bitlakelab.cavchat.feature.chat

import kotlinx.serialization.Serializable
import kotlin.random.Random
import kotlin.time.Clock

@Serializable
enum class MessageRole { User, Assistant, Tool, Info }

/** What the runtime reported about one answer, as Gallery shows it under a message. */
@Serializable
data class MessageStats(
    val ttftMs: Long,
    val prefillMs: Long,
    val decodeMs: Long,
    val latencyMs: Long,
    val prefillTps: Double,
    val decodeTps: Double,
    val promptTokens: Int,
    val completionTokens: Int,
    val reusedTokens: Int = 0,
    val loadMs: Long = 0,
    val engine: String = "",
    val device: String = "",
    /** Encoding the images and the audio of the request. */
    val imageMs: Long = 0,
    val audioMs: Long = 0,
)

/** What a tool showed the user: a title and text, an image, a page (inline where there is a web view), a link. */
@Serializable
data class ToolCard(
    val title: String? = null,
    val text: String? = null,
    val imagePath: String? = null,
    /** Shown inline in a web view (a skill's page, a map). */
    val url: String? = null,
    /** The page only works inside an iframe (Google Maps' embed). */
    val iframe: Boolean = false,
    /** Opened outside the app (the article, the map app). */
    val openUrl: String? = null,
)

@Serializable
data class ToolCallRecord(val id: String, val name: String, val argumentsJson: String)

/**
 * A video sent in a message, as the model takes it: stills ([frames], JPEG files under the
 * conversation's folder) and, when it has one and the platform could read it, its sound ([audio],
 * a WAV file).
 */
@Serializable
data class VideoRecord(
    val name: String,
    val frames: List<String>,
    val audio: String? = null,
    val durationMs: Long = 0,
)

/** A text file sent in a message: its name and a copy of its text under the conversation's folder. */
@Serializable
data class FileRecord(val name: String, val path: String)

/** A file an answer made or changed: its path in the conversation's workspace and the version it wrote. */
@Serializable
data class FileOutput(val path: String, val version: Int)

@Serializable
data class ChatMessageRecord(
    val id: String = newId(),
    val role: MessageRole,
    val text: String = "",
    val reasoning: String? = null,
    /** Image files (paths under the conversation's folder). */
    val images: List<String> = emptyList(),
    /** WAV files (paths under the conversation's folder). */
    val audio: List<String> = emptyList(),
    val videos: List<VideoRecord> = emptyList(),
    /** Text files, given to the model as text. */
    val files: List<FileRecord> = emptyList(),
    /** The skill the user picked for this message (typed /name): its instructions go with it. */
    val skill: String? = null,
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val card: ToolCard? = null,
    val outputs: List<FileOutput> = emptyList(),
    val stats: MessageStats? = null,
    val error: String? = null,
    val finishReason: String? = null,
    val createdAt: Long = nowMs(),
)

@Serializable
data class Conversation(
    val id: String = newId(),
    val taskId: String,
    val modelId: String? = null,
    val title: String = "New chat",
    val createdAt: Long = nowMs(),
    val updatedAt: Long = nowMs(),
    val messages: List<ChatMessageRecord> = emptyList(),
    /** Kept at the top of the chat history. */
    val pinned: Boolean = false,
)

@Serializable
data class ConversationSummary(
    val id: String,
    val taskId: String,
    val title: String,
    val updatedAt: Long,
    val messages: Int,
    val modelId: String? = null,
    val pinned: Boolean = false,
    val createdAt: Long = updatedAt,
    /** The conversation's text, lower-cased and cut short, for the history search. */
    val searchText: String = "",
)

fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

fun newId(): String = buildString {
    repeat(16) { append("0123456789abcdef"[Random.nextInt(16)]) }
}
