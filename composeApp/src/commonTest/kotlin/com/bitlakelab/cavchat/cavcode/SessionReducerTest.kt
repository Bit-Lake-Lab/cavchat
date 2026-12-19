package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.api.RemoteEvent
import com.bitlakelab.cavchat.cavcode.api.SessionInfo
import com.bitlakelab.cavchat.cavcode.api.SessionReducer
import com.bitlakelab.cavchat.cavcode.api.SessionView
import com.bitlakelab.cavchat.cavcode.api.toolSummary
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionReducerTest {
    private val sid = "ses_1"
    private var n = 0

    private fun ev(type: String, vararg data: Pair<String, Any>): RemoteEvent {
        n++
        val d = buildJsonObject {
            put("sessionID", sid)
            for ((k, v) in data) when (v) {
                is String -> put(k, v)
                is Number -> put(k, v)
                is JsonElement -> put(k, v)
                else -> error("type")
            }
        }
        return RemoteEvent.of(buildJsonObject { put("id", "evt_$n"); put("type", type); put("created", 1000L + n); put("data", d) })!!
    }

    private fun SessionView.then(vararg events: RemoteEvent) = events.fold(this) { v, e -> SessionReducer.apply(v, e) }

    private val start = SessionView(info = SessionInfo(sid))

    @Test
    fun aTurnStreamsTextReasoningAndATool() {
        val model = buildJsonObject { put("id", "qwen"); put("providerID", "cavs") }
        val inbox = buildJsonObject { put("type", "user"); put("delivery", "steer"); putJsonObject("payload") { put("text", "hi") } }
        var v = start.then(
            ev("session.inbox.enqueued", "inboxID" to "msg_u", "item" to inbox),
        )
        assertEquals(listOf("hi"), v.inbox.map { it.payload.text })
        v = v.then(
            ev("session.inbox.delivered", "inboxID" to "msg_u"),
            ev("session.execution.started"),
            ev("session.step.started", "assistantMessageID" to "msg_a", "agent" to "build", "model" to model),
            ev("session.reasoning.started", "assistantMessageID" to "msg_a", "ordinal" to 0),
            ev("session.reasoning.delta", "assistantMessageID" to "msg_a", "ordinal" to 0, "delta" to "thin"),
            ev("session.reasoning.delta", "assistantMessageID" to "msg_a", "ordinal" to 0, "delta" to "king"),
            ev("session.text.started", "assistantMessageID" to "msg_a", "ordinal" to 0),
            ev("session.text.delta", "assistantMessageID" to "msg_a", "ordinal" to 0, "delta" to "Hel"),
            ev("session.text.delta", "assistantMessageID" to "msg_a", "ordinal" to 0, "delta" to "lo (coalesced)"),
        )
        assertTrue(v.running)
        assertTrue(v.inbox.isEmpty())
        assertEquals(listOf("user", "assistant"), v.messages.map { it.type })
        assertEquals("msg_u", v.messages[0].id)
        val a = v.messages[1]
        assertEquals("build", a.agent)
        assertEquals(listOf("reasoning", "text"), a.content.map { it.type })
        assertEquals("thinking", a.content[0].text)
        assertEquals("Hello (coalesced)", a.content[1].text)

        v = v.then(
            ev("session.text.ended", "assistantMessageID" to "msg_a", "ordinal" to 0, "text" to "Hello."),
            ev("session.tool.input.started", "assistantMessageID" to "msg_a", "id" to "c1", "name" to "shell"),
            ev("session.tool.input.delta", "assistantMessageID" to "msg_a", "id" to "c1", "delta" to "{\"command\":"),
        )
        assertEquals("Hello.", v.messages[1].content[1].text, "ended replaces the text")
        val streaming = v.messages[1].content[2].state!!
        assertEquals("streaming", streaming.status)
        assertEquals("{\"command\":", (streaming.input as JsonPrimitive).content)

        v = v.then(
            ev("session.tool.called", "assistantMessageID" to "msg_a", "id" to "c1", "input" to buildJsonObject { put("command", "ls") }),
            ev("session.tool.progress", "assistantMessageID" to "msg_a", "id" to "c1", "metadata" to buildJsonObject { put("output", "a") }),
            ev("session.tool.success", "assistantMessageID" to "msg_a", "id" to "c1", "content" to buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", "a\nb") }) }),
            ev("session.step.ended", "assistantMessageID" to "msg_a", "finish" to "stop"),
            ev("session.execution.succeeded"),
        )
        val tool = v.messages[1].content[2].state!!
        assertEquals("completed", tool.status)
        assertEquals("ls", ((tool.input as JsonObject)["command"] as JsonPrimitive).content)
        assertEquals("a\nb", tool.content!!.single().text)
        assertEquals("stop", v.messages[1].finish)
        assertFalse(v.running)
        val idle = v.messages.last()
        assertEquals("idle", idle.type)
        assertEquals("succeeded", idle.outcome)
        assertEquals("msg_${n}", idle.id, "an idle entry takes its event's id, evt_ → msg_")
        assertFalse(v.stale)
    }

    @Test
    fun failuresInterruptionsAndShutdown() {
        val model = buildJsonObject { put("id", "qwen"); put("providerID", "cavs") }
        var v = start.then(
            ev("session.execution.started"),
            ev("session.step.started", "assistantMessageID" to "msg_a", "agent" to "build", "model" to model),
            ev("session.tool.input.started", "assistantMessageID" to "msg_a", "id" to "c1", "name" to "shell"),
            ev("session.tool.failed", "assistantMessageID" to "msg_a", "id" to "c1", "error" to buildJsonObject { put("type", "x"); put("message", "denied") }),
            ev("session.step.failed", "assistantMessageID" to "msg_a", "error" to buildJsonObject { put("type", "model"); put("message", "No model installed") }),
            ev("session.execution.failed", "error" to buildJsonObject { put("type", "model"); put("message", "No model installed") }),
        )
        val a = v.messages.first()
        assertEquals("error", a.content.single().state!!.status)
        assertEquals("denied", a.content.single().state!!.error!!.message)
        assertEquals("No model installed", a.error!!.message)
        assertEquals("failed", v.messages.last().outcome)
        assertEquals("No model installed", v.messages.last().error!!.message)

        // a call stopped before it ran keeps what it was going to do
        v = v.then(
            ev("session.execution.started"),
            ev("session.step.started", "assistantMessageID" to "msg_b", "agent" to "build", "model" to model),
            ev("session.tool.input.started", "assistantMessageID" to "msg_b", "id" to "c2", "name" to "shell"),
            ev("session.tool.input.ended", "assistantMessageID" to "msg_b", "id" to "c2", "text" to """{"command":"git status"}"""),
            ev("session.tool.failed", "assistantMessageID" to "msg_b", "id" to "c2", "error" to buildJsonObject { put("type", "aborted"); put("message", "Interrupted") }),
        )
        val stopped = v.messages.single { it.id == "msg_b" }.content.single().state!!
        assertEquals("git status", toolSummary("shell", stopped.input))

        v = v.then(ev("session.execution.started"), ev("session.execution.interrupted", "reason" to "user"))
        assertEquals("interrupted", v.messages.last().outcome)
        val count = v.messages.size
        v = v.then(ev("session.execution.started"), ev("session.execution.interrupted", "reason" to "shutdown"))
        assertEquals(count, v.messages.size, "a shutdown adds nothing")
        assertFalse(v.running)
    }

    @Test
    fun toolSummariesReadStreamedInput() {
        assertEquals("git status --short", toolSummary("shell", JsonPrimitive("""{"command":"git status --short","description":"x"}""")))
        assertNull(toolSummary("shell", JsonPrimitive("""{"command":"git sta""")), "partial input shows nothing")
        assertEquals("src/a.kt", toolSummary("read", buildJsonObject { put("filePath", "src/a.kt") }))
    }

    @Test
    fun permissionsFormsAndOtherSessions() {
        val req = ev(
            "permission.asked", "id" to "per_1", "action" to "edit",
            "resources" to buildJsonArray { add("src/a.kt") },
        )
        var v = start.then(req, req)
        assertEquals(listOf("per_1"), v.permissions.map { it.id }, "asked twice, listed once")
        assertEquals("edit", v.permissions.single().action)
        v = v.then(ev("permission.replied", "requestID" to "per_1", "reply" to "once"))
        assertTrue(v.permissions.isEmpty())

        val form = buildJsonObject {
            put("id", "frm_1"); put("sessionID", sid); put("title", "Question")
            putJsonObject("metadata") { put("kind", "question") }
            put("fields", buildJsonArray { add(buildJsonObject { put("key", "q0"); put("type", "string"); put("description", "Which?") }) })
        }
        n++
        v = SessionReducer.apply(v, RemoteEvent.of(buildJsonObject { put("id", "evt_f"); put("type", "form.created"); put("created", 5); put("data", buildJsonObject { put("form", form) }) })!!)
        assertTrue(v.forms.single().isQuestion)
        assertEquals("Which?", v.forms.single().fields.single().description)
        v = v.then(ev("form.replied", "id" to "frm_1"))
        assertTrue(v.forms.isEmpty())

        // another session's events change nothing here
        val other = RemoteEvent.of(buildJsonObject {
            put("id", "evt_o"); put("type", "session.execution.started"); put("created", 1)
            putJsonObject("data") { put("sessionID", "ses_other") }
        })!!
        assertEquals(v, SessionReducer.apply(v, other))
    }

    @Test
    fun everyKindOfInboxItemShowsWithoutABlankPrompt() {
        fun item(type: String, payload: JsonObject) = buildJsonObject { put("type", type); put("delivery", "queue"); put("payload", payload) }
        var v = start.then(
            ev("session.inbox.enqueued", "inboxID" to "msg_u", "item" to item("user", buildJsonObject { put("text", "next") })),
            ev("session.inbox.enqueued", "inboxID" to "msg_c", "item" to item("compaction", buildJsonObject {})),
            ev("session.inbox.enqueued", "inboxID" to "msg_m", "item" to item("move", buildJsonObject {
                putJsonObject("location") { put("directory", "/Users/ana/code/other") }; put("projectID", "prj_2")
            })),
            ev("session.inbox.enqueued", "inboxID" to "msg_s", "item" to item("synthetic", buildJsonObject { put("text", "for the model"); put("description", "Files changed") })),
        )
        assertEquals(listOf("user", "compaction", "move", "synthetic"), v.inbox.map { it.type })
        assertEquals(listOf(true, false, false, false), v.inbox.map { it.isPrompt })
        assertEquals("Summarizing the conversation (queued)", v.inbox[1].note)
        assertEquals("Moving to /Users/ana/code/other (queued)", v.inbox[2].note)
        assertEquals("Files changed (queued)", v.inbox[3].note)

        v = v.then(ev("session.inbox.delivery.changed", "inboxID" to "msg_u", "delivery" to "steer"))
        assertEquals("steer", v.inbox.first().delivery)

        v = v.then(
            ev("session.inbox.delivered", "inboxID" to "msg_c"),
            ev("session.inbox.delivered", "inboxID" to "msg_m"),
            ev("session.inbox.delivered", "inboxID" to "msg_s"),
            ev("session.inbox.delivered", "inboxID" to "msg_u"),
        )
        assertTrue(v.inbox.isEmpty())
        assertFalse(v.stale)
        // no blank user bubble for the summary or the move; the note reaches the transcript as such
        assertEquals(listOf("synthetic" to "Files changed", "user" to "next"), v.messages.map { it.type to (it.description ?: it.text) })
    }

    @Test
    fun syntheticSkillShellAndUnarchiveEvents() {
        val shell = { status: String, exit: JsonElement? -> buildJsonObject {
            put("id", "sh_1"); put("status", status); put("command", "npm test"); put("cwd", "/p"); put("shell", "zsh"); put("file", "/tmp/sh_1")
            if (exit != null) put("exit", exit)
            putJsonObject("metadata") {}; putJsonObject("time") { put("started", 1) }
        } }
        var v = start.copy(info = SessionInfo(sid, time = com.bitlakelab.cavchat.cavcode.api.SessionTime(archived = 5))).then(
            ev("session.unarchived"),
            ev("session.synthetic", "text" to "Note for the model", "description" to "Instructions updated"),
            ev("session.skill.activated", "id" to "skl_1", "name" to "release-notes", "text" to "…"),
            ev("session.shell.started", "shell" to shell("running", null)),
        )
        assertNull(v.info?.time?.archived)
        assertEquals(listOf("synthetic", "skill", "shell"), v.messages.map { it.type })
        assertEquals("msg_2", v.messages[0].id) // derived from the event id
        assertEquals("release-notes", v.messages[1].name)
        assertEquals("running", v.messages[2].status)

        val output = buildJsonObject { put("output", "1 failing\n"); put("cursor", 10); put("size", 10); put("truncated", false) }
        v = v.then(ev("session.shell.ended", "shell" to shell("exited", JsonPrimitive(1)), "output" to output))
        val ended = v.messages.single { it.type == "shell" }
        assertEquals("exited", ended.status)
        assertEquals("1", ended.exitLabel)
        assertEquals("1 failing\n", ended.output?.output)

        // an exit the app does not expect still reads
        v = v.then(ev("session.shell.ended", "shell" to shell("exited", JsonPrimitive("Infinity")), "output" to output))
        assertEquals("Infinity", v.messages.single { it.type == "shell" }.exitLabel)

        // the end of a shell started before the page read asks for a fresh read
        assertTrue(start.then(ev("session.shell.ended", "shell" to shell("exited", JsonPrimitive(0)), "output" to output)).stale)
    }

    @Test
    fun anEventAboutAMessageNotReadMarksTheViewStale() {
        val v = start.then(ev("session.text.delta", "assistantMessageID" to "msg_unknown", "ordinal" to 0, "delta" to "x"))
        assertTrue(v.stale)
        assertTrue(v.messages.isEmpty())
    }
}
