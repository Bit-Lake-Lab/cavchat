package com.bitlakelab.cavchat.cavcode.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/*
 * The payloads of CavCode's API as its remote channel carries them (CavCode docs/remote-api.md
 * §6, a draft that follows opencode's API). Only what the app shows is declared; unknown fields
 * are ignored. Shapes that vary by `type` are one class with the union of their fields.
 */

@Serializable
data class ModelRef(val id: String, val providerID: String = "cavs", val variant: String? = null)

@Serializable
data class TokenUsage(val input: Long = 0, val output: Long = 0, val reasoning: Long = 0)

@Serializable
data class SessionError(val type: String = "", val message: String = "", val status: Int? = null)

@Serializable
data class HostInfo(val version: String = "", val hostname: String? = null)

@Serializable
data class Project(
    val id: String,
    val canonical: String,
    val name: String? = null,
    val vcs: String? = null,
    val time: ProjectTime = ProjectTime(),
) {
    /** The project's name, else its folder's. */
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: canonical.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { canonical }
}

@Serializable
data class ProjectTime(val created: Long = 0, val updated: Long = 0, val active: Long = 0, val archived: Long? = null)

@Serializable
data class Location(val directory: String = "")

@Serializable
data class SessionInfo(
    val id: String,
    val parentID: String? = null,
    val projectID: String = "",
    val title: String? = null,
    val agent: String? = null,
    val model: ModelRef? = null,
    val location: Location = Location(),
    val outcome: String? = null,
    val time: SessionTime = SessionTime(),
)

@Serializable
data class SessionTime(
    val created: Long = 0,
    val updated: Long = 0,
    val busy: Long? = null,
    val idle: Long? = null,
    val archived: Long? = null,
)

@Serializable
data class Cursor(val previous: String? = null, val next: String? = null)

@Serializable
data class Page<T>(val data: List<T> = emptyList(), val cursor: Cursor? = null)

@Serializable
data class DataOf<T>(val data: T)

@Serializable
data class MessageTime(val created: Long = 0, val firstToken: Long? = null, val completed: Long? = null)

/** One entry of a conversation: `user`, `assistant`, `idle` (end of a turn) and the rest. */
@Serializable
data class Message(
    val id: String,
    val type: String,
    val time: MessageTime = MessageTime(),
    // user, synthetic, system, skill
    val text: String? = null,
    val files: List<PromptFile>? = null,
    // assistant, agent-switched, model-switched
    val agent: String? = null,
    val model: ModelRef? = null,
    val content: List<AssistantContent> = emptyList(),
    val finish: String? = null,
    val error: SessionError? = null,
    val retry: Retry? = null,
    // idle
    val outcome: String? = null,
    // synthetic, system
    val description: String? = null,
    // skill
    val name: String? = null,
    // shell, compaction
    val shellID: String? = null,
    val command: String? = null,
    val status: String? = null,
    /** A shell's exit: a number, but read as whatever comes (a fraction, a string such as "Infinity"). */
    val exit: JsonElement? = null,
    val output: ShellOutput? = null,
    val summary: String? = null,
) {
    /** The shell's exit code as a number, when it reads as one. */
    val exitCode: Double?
        get() {
            val p = exit as? JsonPrimitive ?: return null
            return when (p.content) {
                "Infinity" -> Double.POSITIVE_INFINITY
                "-Infinity" -> Double.NEGATIVE_INFINITY
                else -> p.doubleOrNull
            }
        }

    /** The exit as shown: "2", "1.5", "Infinity"; null when there is none. */
    val exitLabel: String?
        get() {
            val p = exit as? JsonPrimitive ?: return null
            if (p is kotlinx.serialization.json.JsonNull) return null
            val n = exitCode
            return if (n != null && n.isFinite() && n == kotlin.math.floor(n) && kotlin.math.abs(n) < 1e15) n.toLong().toString() else p.content
        }
}

@Serializable
data class Retry(val attempt: Int = 0, val at: Long = 0, val error: SessionError? = null)

@Serializable
data class ShellOutput(val output: String = "", val truncated: Boolean = false)

@Serializable
data class PromptFile(val data: String? = null, val mime: String = "", val name: String? = null)

/** `text`, `reasoning` or `tool`. */
@Serializable
data class AssistantContent(
    val type: String,
    val text: String? = null,
    val id: String? = null,
    val name: String? = null,
    val state: ToolState? = null,
)

/** `streaming` (input still arriving), `running`, `completed` or `error`. */
@Serializable
data class ToolState(
    val status: String,
    /** The raw partial JSON while streaming, the input object after. */
    val input: JsonElement? = null,
    val metadata: JsonObject? = null,
    val content: List<ToolContent>? = null,
    val error: SessionError? = null,
)

@Serializable
data class ToolContent(val type: String, val text: String? = null, val uri: String? = null, val mime: String? = null, val name: String? = null)

/**
 * Work waiting in the session's inbox: a prompt sent while the agent was busy (`user`), a note
 * for the model (`synthetic`), a summary of the conversation (`compaction`) or a move to another
 * folder (`move`).
 */
@Serializable
data class InboxItem(
    val id: String,
    val sessionID: String = "",
    val type: String = "user",
    val time: MessageTime = MessageTime(),
    val payload: InboxPayload = InboxPayload(),
    val delivery: String = "steer",
) {
    /** A prompt the user sent, shown as theirs and cancellable. */
    val isPrompt: Boolean get() = type == "user"

    /** What the queue shows for an item that is not a prompt; null for one to leave out. */
    val note: String?
        get() = when (type) {
            "compaction" -> "Summarizing the conversation (queued)"
            "move" -> "Moving to ${payload.location?.directory?.takeIf { it.isNotBlank() } ?: "another folder"} (queued)"
            "synthetic" -> payload.description?.takeIf { it.isNotBlank() }?.let { "$it (queued)" }
            else -> null
        }
}

@Serializable
data class InboxPayload(
    val text: String = "",
    // synthetic
    val description: String? = null,
    // move
    val location: Location? = null,
)

@Serializable
data class PermissionRequest(
    val id: String,
    val sessionID: String = "",
    val action: String = "",
    val resources: List<String> = emptyList(),
    val save: List<String>? = null,
    val message: String? = null,
    val metadata: JsonObject? = null,
    val source: PermissionSource? = null,
)

@Serializable
data class PermissionSource(val type: String = "tool", val messageID: String = "", val id: String = "")

@Serializable
data class FormInfo(
    val id: String,
    val sessionID: String = "",
    val title: String = "",
    val metadata: FormMetadata? = null,
    val fields: List<FormField> = emptyList(),
) {
    val isQuestion: Boolean get() = metadata?.kind == "question"
}

@Serializable
data class FormMetadata(val kind: String? = null)

@Serializable
data class FormField(
    val key: String,
    val title: String? = null,
    val description: String? = null,
    val type: String = "string",
    val options: List<FormOption>? = null,
    val custom: Boolean = false,
)

@Serializable
data class FormOption(val value: String, val label: String = value, val description: String? = null)

@Serializable
data class AgentInfo(
    val id: String,
    val name: String = id,
    val description: String? = null,
    val mode: String = "primary",
    val hidden: Boolean = false,
    val model: ModelRef? = null,
) {
    /** Offered as a choice: not a subagent, not hidden. */
    val selectable: Boolean get() = mode != "subagent" && !hidden
}

@Serializable
data class ModelInfo(
    val id: String,
    val providerID: String = "cavs",
    val name: String = id,
    val family: String? = null,
    val enabled: Boolean = true,
) {
    val ref: ModelRef get() = ModelRef(id, providerID)
}

@Serializable
internal data class LocationData<T>(val data: T? = null)

/** An error from CavCode's API or from the host's tunnel: `{"_tag", "message"}`. */
class CavCodeApiException(val status: Int, val tag: String, message: String) : Exception(message)
