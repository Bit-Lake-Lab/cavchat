package com.bitlakelab.cavchat.cavcode.api

import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** What a session screen shows: the conversation and what waits for the user. */
data class SessionView(
    val info: SessionInfo? = null,
    val messages: List<Message> = emptyList(),
    val inbox: List<InboxItem> = emptyList(),
    val permissions: List<PermissionRequest> = emptyList(),
    val forms: List<FormInfo> = emptyList(),
    val running: Boolean = false,
    /** `cursor.next` of the oldest page read, when there are older messages. */
    val older: String? = null,
    /** An event referred to something this view does not have: read the session again. */
    val stale: Boolean = false,
)

/** One event of `/api/event`: the envelope (CavCode docs/remote-api.md §7). */
data class RemoteEvent(val id: String, val type: String, val created: Long, val data: JsonObject) {
    val sessionId: String?
        get() = data.string("sessionID") ?: (data["form"] as? JsonObject)?.string("sessionID")

    companion object {
        fun of(envelope: JsonObject): RemoteEvent? {
            val type = envelope.string("type") ?: return null
            return RemoteEvent(
                id = envelope.string("id").orEmpty(),
                type = type,
                created = (envelope["created"] as? JsonPrimitive)?.longOrNull ?: 0L,
                data = envelope["data"] as? JsonObject ?: JsonObject(emptyMap()),
            )
        }
    }
}

/**
 * Applies CavCode's events to a session's view, as opencode's own client does
 * (`client/src/solid/data.ts`): text and reasoning deltas append to the newest part of their
 * kind and `*.ended` replaces it, tools move streaming → running → completed or error, the end
 * of a turn adds an `idle` entry whose id is the event's with `evt_` → `msg_`.
 */
object SessionReducer {
    private val json = Tunnel.json

    fun apply(view: SessionView, e: RemoteEvent): SessionView {
        val sid = view.info?.id ?: return view
        if (e.sessionId != sid) return view
        val d = e.data
        return when (e.type) {
            "session.renamed" -> view.withInfo { it.copy(title = d.string("title") ?: it.title) }
            "session.agent.selected" -> view.withInfo { it.copy(agent = d.string("agent") ?: it.agent) }
            "session.model.selected" -> view.withInfo { it.copy(model = d.decode("model", ModelRef.serializer()) ?: it.model) }
            "session.archived" -> view.withInfo { it.copy(time = it.time.copy(archived = e.created)) }
            "session.unarchived" -> view.withInfo { it.copy(time = it.time.copy(archived = null)) }
            "session.moved" -> view.withInfo { info ->
                d.decode("location", Location.serializer())?.let { info.copy(location = it, projectID = d.string("projectID") ?: info.projectID) } ?: info
            }

            "session.execution.started" -> view.copy(running = true)
            "session.execution.succeeded", "session.execution.failed", "session.execution.interrupted" -> {
                val idle = view.copy(running = false, messages = view.messages.map { m -> if (m.retry != null) m.copy(retry = null) else m })
                if (e.type == "session.execution.interrupted" && d.string("reason") == "shutdown") return idle
                val outcome = when (e.type) {
                    "session.execution.succeeded" -> "succeeded"
                    "session.execution.failed" -> "failed"
                    else -> "interrupted"
                }
                idle.insert(Message(derivedId(e.id), "idle", MessageTime(e.created), outcome = outcome, error = d.decode("error", SessionError.serializer())))
            }

            "session.inbox.enqueued" -> {
                val itemObj = d["item"] as? JsonObject ?: return view
                val inboxId = d.string("inboxID") ?: return view
                val item = decode(itemObj, InboxItem.serializer(), extra = mapOf("id" to inboxId, "sessionID" to sid)) ?: return view
                view.copy(inbox = view.inbox.filter { it.id != inboxId } + item.copy(time = MessageTime(e.created)))
            }
            "session.inbox.cancelled" -> view.copy(inbox = view.inbox.filter { it.id != d.string("inboxID") })
            "session.inbox.delivery.changed" -> {
                val inboxId = d.string("inboxID") ?: return view
                val delivery = d.string("delivery") ?: return view
                view.copy(inbox = view.inbox.map { if (it.id == inboxId) it.copy(delivery = delivery) else it })
            }
            "session.inbox.delivered" -> {
                val inboxId = d.string("inboxID") ?: return view
                val item = view.inbox.firstOrNull { it.id == inboxId }
                val rest = view.copy(inbox = view.inbox.filter { it.id != inboxId })
                when {
                    rest.messages.any { it.id == inboxId } -> rest
                    item?.type == "user" -> rest.copy(messages = rest.messages + Message(inboxId, "user", MessageTime(e.created), text = item.payload.text))
                    item?.type == "synthetic" -> rest.insert(
                        Message(inboxId, "synthetic", MessageTime(e.created), text = item.payload.text, description = item.payload.description),
                    )
                    // a summary or a move arrives as its own events (compaction, session.moved)
                    item != null -> rest
                    else -> rest.copy(stale = true)
                }
            }

            "session.synthetic" -> view.insert(
                Message(derivedId(e.id), "synthetic", MessageTime(e.created), text = d.string("text"), description = d.string("description")),
            )
            "session.skill.activated" -> view.insert(
                Message(derivedId(e.id), "skill", MessageTime(e.created), name = d.string("name") ?: d.string("id"), text = d.string("text")),
            )
            "session.shell.started" -> {
                val shell = d["shell"] as? JsonObject ?: return view
                view.insert(
                    Message(
                        derivedId(e.id), "shell", MessageTime(e.created),
                        shellID = shell.string("id"), command = shell.string("command"), status = shell.string("status") ?: "running", exit = shell["exit"],
                    ),
                )
            }
            "session.shell.ended" -> {
                val shell = d["shell"] as? JsonObject ?: return view
                val shellId = shell.string("id") ?: return view
                val i = view.messages.indexOfLast { it.type == "shell" && it.shellID == shellId }
                if (i < 0) return view.copy(stale = true)
                val output = d.decode("output", ShellOutput.serializer())
                view.copy(
                    messages = view.messages.toMutableList().also {
                        it[i] = it[i].copy(status = shell.string("status") ?: "exited", exit = shell["exit"], output = output ?: it[i].output)
                    },
                )
            }

            "session.step.started" -> {
                val mid = d.string("assistantMessageID") ?: return view
                val agent = d.string("agent")
                val model = d.decode("model", ModelRef.serializer())
                val started = (d["started"] as? JsonPrimitive)?.longOrNull ?: e.created
                val existing = view.messages.indexOfFirst { it.id == mid }
                if (existing >= 0) {
                    view.edit(mid) { it.copy(agent = agent ?: it.agent, model = model ?: it.model, retry = null, error = null, finish = null) }
                } else {
                    view.copy(messages = view.messages + Message(mid, "assistant", MessageTime(started), agent = agent, model = model))
                }
            }
            "session.step.ended" -> view.editAssistant(d) { it.copy(finish = d.string("finish"), time = it.time.copy(completed = e.created)) }
            "session.step.failed" -> view.editAssistant(d) {
                it.copy(finish = d.string("finish") ?: "error", error = d.decode("error", SessionError.serializer()), retry = null, time = it.time.copy(completed = e.created))
            }
            "session.retry.scheduled" -> view.editAssistant(d) {
                it.copy(retry = Retry(attempt = d.int("attempt"), at = (d["at"] as? JsonPrimitive)?.longOrNull ?: 0, error = d.decode("error", SessionError.serializer())))
            }

            "session.text.started" -> view.editAssistant(d) { it.copy(content = it.content + AssistantContent("text", text = "")) }
            "session.text.delta" -> view.editAssistant(d) { it.editLast("text") { p -> p.copy(text = (p.text ?: "") + d.string("delta").orEmpty()) } }
            "session.text.ended" -> view.editAssistant(d) { it.editLast("text") { p -> p.copy(text = d.string("text") ?: p.text) } }
            "session.reasoning.started" -> view.editAssistant(d) { it.copy(content = it.content + AssistantContent("reasoning", text = "")) }
            "session.reasoning.delta" -> view.editAssistant(d) { it.editLast("reasoning") { p -> p.copy(text = (p.text ?: "") + d.string("delta").orEmpty()) } }
            "session.reasoning.ended" -> view.editAssistant(d) { it.editLast("reasoning") { p -> p.copy(text = d.string("text") ?: p.text) } }

            "session.tool.input.started" -> view.editAssistant(d) {
                val id = d.string("id") ?: return@editAssistant it
                it.copy(content = it.content + AssistantContent("tool", id = id, name = d.string("name"), state = ToolState("streaming", JsonPrimitive(""))))
            }
            "session.tool.input.delta" -> view.editTool(d) { t ->
                if (t.status != "streaming") t else t.copy(input = JsonPrimitive(((t.input as? JsonPrimitive)?.content ?: "") + d.string("delta").orEmpty()))
            }
            "session.tool.input.ended" -> view.editTool(d) { t -> if (t.status != "streaming") t else t.copy(input = JsonPrimitive(d.string("text").orEmpty())) }
            "session.tool.called" -> view.editTool(d) { ToolState("running", d["input"], JsonObject(emptyMap())) }
            "session.tool.progress" -> view.editTool(d) { t -> if (t.status != "running") t else t.copy(metadata = d["metadata"] as? JsonObject) }
            "session.tool.success" -> view.editTool(d) { t ->
                ToolState("completed", t.input, d["metadata"] as? JsonObject ?: t.metadata, d.decodeList("content", ToolContent.serializer()))
            }
            "session.tool.failed" -> view.editTool(d) { t ->
                ToolState(
                    // a call that failed before it ran keeps the input it streamed, read as JSON once it is whole
                    "error", (t.input as? JsonPrimitive)?.let { parseInput(it.content) } ?: t.input.takeUnless { it is JsonPrimitive }, d["metadata"] as? JsonObject,
                    d.decodeList("content", ToolContent.serializer()), d.decode("error", SessionError.serializer()),
                )
            }

            "session.compaction.started" -> view.insert(
                Message(d.string("inputID") ?: derivedId(e.id), "compaction", MessageTime(e.created), status = "running"),
            )
            "session.compaction.ended", "session.compaction.failed" -> {
                val status = if (e.type.endsWith("ended")) "completed" else "failed"
                val idx = view.messages.indexOfLast { it.type == "compaction" && it.status == "running" }
                if (idx < 0) view.copy(stale = true)
                else view.copy(messages = view.messages.toMutableList().also { it[idx] = it[idx].copy(status = status, summary = d.string("text"), error = d.decode("error", SessionError.serializer())) })
            }
            "session.revert.committed" -> {
                val to = d.string("to") ?: return view
                val at = view.messages.indexOfFirst { it.id == to }
                if (at < 0) view else view.copy(messages = view.messages.subList(0, at))
            }

            "permission.asked" -> {
                val r = decode(d, PermissionRequest.serializer()) ?: return view
                if (view.permissions.any { it.id == r.id }) view else view.copy(permissions = view.permissions + r)
            }
            "permission.replied" -> view.copy(permissions = view.permissions.filter { it.id != d.string("requestID") })
            "form.created" -> {
                val f = (d["form"] as? JsonObject)?.let { decode(it, FormInfo.serializer()) } ?: return view
                if (view.forms.any { it.id == f.id }) view else view.copy(forms = view.forms + f)
            }
            "form.replied", "form.cancelled" -> view.copy(forms = view.forms.filter { it.id != d.string("id") })
            else -> view
        }
    }

    /** The id of a message made from an event (`evt_…` → `msg_…`). */
    fun derivedId(eventId: String): String = if (eventId.startsWith("evt_")) "msg_" + eventId.removePrefix("evt_") else eventId

    private fun SessionView.withInfo(f: (SessionInfo) -> SessionInfo) = copy(info = info?.let(f))

    /** Adds [m] in time order (or replaces the message with its id). */
    private fun SessionView.insert(m: Message): SessionView {
        if (messages.any { it.id == m.id }) return copy(messages = messages.map { if (it.id == m.id) m else it })
        val at = messages.indexOfFirst { it.time.created > m.time.created }.takeIf { it >= 0 } ?: messages.size
        return copy(messages = messages.toMutableList().also { it.add(at, m) })
    }

    private fun SessionView.edit(id: String, f: (Message) -> Message): SessionView {
        val i = messages.indexOfFirst { it.id == id }
        if (i < 0) return copy(stale = true)
        return copy(messages = messages.toMutableList().also { it[i] = f(it[i]) })
    }

    private fun SessionView.editAssistant(d: JsonObject, f: (Message) -> Message): SessionView {
        val id = d.string("assistantMessageID") ?: return this
        return edit(id) { if (it.type == "assistant") f(it) else it }
    }

    private fun SessionView.editTool(d: JsonObject, f: (ToolState) -> ToolState): SessionView {
        val toolId = d.string("id") ?: return this
        var found = false
        val next = editAssistant(d) { m ->
            m.copy(
                content = m.content.map { p ->
                    if (p.type == "tool" && p.id == toolId) {
                        found = true
                        p.copy(state = f(p.state ?: ToolState("streaming", JsonPrimitive(""))))
                    } else p
                },
            )
        }
        return if (found) next else next.copy(stale = true)
    }

    private fun Message.editLast(type: String, f: (AssistantContent) -> AssistantContent): Message {
        val i = content.indexOfLast { it.type == type }
        if (i < 0) return copy(content = content + f(AssistantContent(type, text = "")))
        return copy(content = content.toMutableList().also { it[i] = f(it[i]) })
    }

    private fun <T> decode(o: JsonObject, s: KSerializer<T>, extra: Map<String, String> = emptyMap()): T? = runCatching {
        val obj = if (extra.isEmpty()) o else JsonObject(o + extra.mapValues { JsonPrimitive(it.value) })
        json.decodeFromJsonElement(s, obj)
    }.getOrNull()

    private fun <T> JsonObject.decode(key: String, s: KSerializer<T>): T? = this[key]?.let { runCatching { json.decodeFromJsonElement(s, it) }.getOrNull() }

    private fun <T> JsonObject.decodeList(key: String, s: KSerializer<T>): List<T>? =
        this[key]?.let { runCatching { json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(s), it) }.getOrNull() }

    private fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0
}

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A short, readable summary of a tool call's input: its command, path or pattern. */
/** A tool input streamed as JSON text, as an object; null while it is still partial. */
internal fun parseInput(raw: String): JsonObject? = runCatching { Tunnel.json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

fun toolSummary(name: String?, input: JsonElement?): String? {
    // while it streams, the input is raw JSON text: read it once it is whole, else wait
    val o = input as? JsonObject ?: (input as? JsonPrimitive)?.content?.let(::parseInput) ?: return null
    for (key in listOf("command", "description", "filePath", "file_path", "path", "pattern", "url", "query", "prompt", "name")) {
        o.string(key)?.takeIf { it.isNotBlank() }?.let { return it.lineSequence().first().take(160) }
    }
    return null
}
