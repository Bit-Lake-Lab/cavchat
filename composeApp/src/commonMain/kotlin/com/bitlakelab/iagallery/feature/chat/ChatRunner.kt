package com.bitlakelab.iagallery.feature.chat

import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.cavs.mesh.ToolCall
import com.bitlakelab.cavs.mesh.ToolSpec
import com.bitlakelab.iagallery.engine.MeshClient
import com.bitlakelab.iagallery.settings.ModelConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.TimeSource

/** Turns stored messages into the runtime's chat request. */
object ChatRequests {
    fun messages(
        history: List<ChatMessageRecord>,
        systemPrompt: String?,
        readMedia: (String) -> ByteArray?,
        /** Off when the model cannot take them: earlier attachments are left out of the request. */
        images: Boolean = true,
        audio: Boolean = true,
    ): List<ChatMessage> = buildList {
        if (!systemPrompt.isNullOrBlank()) add(ChatMessage(Role.System, listOf(Part.Text(systemPrompt))))
        history.forEach { m ->
            when (m.role) {
                MessageRole.User -> add(
                    ChatMessage(
                        Role.User,
                        buildList {
                            if (images) m.images.forEach { p -> readMedia(p)?.let { add(Part.Image(it, mimeOf(p))) } }
                            if (audio) m.audio.forEach { p -> readMedia(p)?.let { add(Part.Audio(it)) } }
                            if (m.text.isNotEmpty() || isEmpty()) add(Part.Text(m.text))
                        },
                    ),
                )
                MessageRole.Assistant -> if (m.error == null) add(
                    ChatMessage(
                        Role.Assistant, listOf(Part.Text(m.text)),
                        toolCalls = m.toolCalls.map { ToolCall(it.id, it.name, it.argumentsJson) },
                    ),
                )
                MessageRole.Tool -> add(ChatMessage(Role.Tool, listOf(Part.Text(m.text)), toolCallId = m.toolCallId))
                MessageRole.Info -> Unit
            }
        }
    }

    fun request(
        messages: List<ChatMessage>,
        config: ModelConfig,
        session: String?,
        tools: List<ToolSpec> = emptyList(),
        reasoning: Boolean = config.thinking,
        greedy: Boolean = false,
    ) = ChatRequest(
        messages = messages,
        tools = tools,
        temperature = if (greedy) 0f else config.temperature,
        topP = config.topP,
        topK = config.topK,
        maxTokens = config.maxTokens,
        session = session,
        reasoning = reasoning,
    )

    fun mimeOf(path: String) = when (path.substringAfterLast('.').lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }
}

/** One answer being produced: the text so far, then the runtime's response and the timings. */
sealed interface RunUpdate {
    data class Text(val soFar: String, val firstTokenMs: Long) : RunUpdate
    data class Done(val response: ChatResponse, val stats: MessageStats) : RunUpdate
}

/** The shortest time between two [RunUpdate.Text]: about 30 updates a second, whatever the decode speed. */
const val TEXT_UPDATE_MS = 33L

/**
 * Streams one request and measures it from the app's side as well as the runtime's. The text is
 * handed on at most every [TEXT_UPDATE_MS] (the first piece at once, the rest before [RunUpdate.Done]),
 * so a fast model does not redraw the screen for every token.
 */
fun MeshClient.run(model: String, request: ChatRequest, textUpdateMs: Long = TEXT_UPDATE_MS): Flow<RunUpdate> = flow {
    val start = TimeSource.Monotonic.markNow()
    var firstMs = -1L
    val text = StringBuilder()
    var lastText: TimeSource.Monotonic.ValueTimeMark? = null
    var pending = false
    chatStream(model, request).collect { ev ->
        when (ev) {
            is ChatEvent.Delta -> {
                if (firstMs < 0) firstMs = start.elapsedNow().inWholeMilliseconds
                text.append(ev.text)
                val last = lastText
                if (last == null || last.elapsedNow().inWholeMilliseconds >= textUpdateMs) {
                    emit(RunUpdate.Text(text.toString(), firstMs))
                    lastText = TimeSource.Monotonic.markNow()
                    pending = false
                } else {
                    pending = true
                }
            }
            is ChatEvent.Done -> {
                if (pending) emit(RunUpdate.Text(text.toString(), firstMs))
                pending = false
                val r = ev.response
                val latency = start.elapsedNow().inWholeMilliseconds
                val t = r.timings
                emit(
                    RunUpdate.Done(
                        r,
                        MessageStats(
                            ttftMs = if (t.ttftMs > 0) t.ttftMs else firstMs.coerceAtLeast(0),
                            prefillMs = t.prefillMs, decodeMs = t.decodeMs, latencyMs = latency,
                            prefillTps = t.prefillTps, decodeTps = t.decodeTps,
                            promptTokens = r.promptTokens, completionTokens = r.completionTokens,
                            reusedTokens = t.reusedTokens, loadMs = t.loadMs, engine = r.engine, device = r.device,
                            imageMs = t.imageMs, audioMs = t.audioMs,
                        ),
                    ),
                )
            }
        }
    }
}
