package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.FormInfo
import com.bitlakelab.cavchat.cavcode.api.Message
import com.bitlakelab.cavchat.cavcode.api.PermissionRequest
import com.bitlakelab.cavchat.cavcode.api.RemoteEvent
import com.bitlakelab.cavchat.cavcode.api.SessionInfo
import com.bitlakelab.cavchat.cavcode.api.SessionReducer
import com.bitlakelab.cavchat.cavcode.api.SessionView
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.FrameCipher
import com.bitlakelab.cavchat.cavcode.remote.Fragments
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.RemoteKeyPair
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import com.bitlakelab.cavchat.cavcode.remote.TunnelMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Clock

/**
 * A stand-in for CavCode's side of a remote channel: canned answers to the API routes the app
 * uses (CavCode docs/remote-api.md §5) and a scripted agent run on every prompt (reasoning,
 * streamed text, a shell tool that asks for permission, a question when the prompt asks for
 * one), as events. One instance serves every channel, like a real host.
 *
 * [step] is the pause between streamed pieces (0 in unit tests).
 */
class FakeCavCodeHost(private val scope: CoroutineScope, private val step: Long = 0, private val version: String = "0.1.0") {
    private val json = Tunnel.json
    private val lock = Mutex()
    private var seq = 0L
    private fun now() = Clock.System.now().toEpochMilliseconds()

    val projects = listOf(
        project("prj_cavchat", "/Users/ana/code/cavchat", "cavchat", now() - 60_000),
        project("prj_site", "/Users/ana/code/website", null, now() - 86_400_000),
    )

    /** The sessions and what each one holds, as the real host would keep them. */
    private val sessions = LinkedHashMap<String, SessionView>()
    private val running = HashMap<String, Job>()

    /** The permission replies and form answers a running turn waits for. */
    private val waits = HashMap<String, CompletableDeferred<JsonObject>>()

    /** Every request the host answered: method and path. */
    val requests = mutableListOf<String>()

    private class Sub(val channel: HostChannel, val id: Int, val types: Set<String>?)

    private val subs = mutableListOf<Sub>()

    init {
        val t = now()
        val dir = projects[0].canonical
        val s1 = SessionInfo(
            "ses_0001fixlogin", projectID = "prj_cavchat", title = "Fix the login redirect", agent = "build",
            model = com.bitlakelab.cavchat.cavcode.api.ModelRef("qwen3-coder-30b"),
            location = com.bitlakelab.cavchat.cavcode.api.Location(dir),
            time = com.bitlakelab.cavchat.cavcode.api.SessionTime(created = t - 3_600_000, updated = t - 1_200_000),
        )
        sessions[s1.id] = SessionView(info = s1, messages = historyOf(s1.id, t - 3_500_000))
        val s2 = s1.copy(id = "ses_0002darkmode", title = "Add dark mode tests", time = s1.time.copy(created = t - 7_200_000, updated = t - 7_000_000))
        sessions[s2.id] = SessionView(info = s2, messages = emptyList())
    }

    /** One client's channel to this host. [send] takes plaintext tunnel messages (fragmented here). */
    inner class HostChannel(private val sendText: suspend (String) -> Unit) {
        private val frags = Fragments.Reassembler()
        private val sending = Mutex()

        suspend fun send(m: TunnelMessage) = sending.withLock {
            for (part in Fragments.split(Tunnel.encode(m))) sendText(part)
        }

        suspend fun receive(text: String) {
            var m = Tunnel.decode(text) ?: return
            if (m is TunnelMessage.Frag) m = Tunnel.decode(frags.accept(m) ?: return) ?: return
            handle(this, m)
        }

        suspend fun closed() = lock.withLock { subs.removeAll { it.channel === this } }
    }

    /** The host side of an encrypted channel: decrypts what the client sends, encrypts what goes back. */
    class Encrypted(host: FakeCavCodeHost, private val cipher: FrameCipher, private val sendPayload: suspend (String) -> Unit) {
        private val sendLock = Mutex()
        val channel = host.HostChannel { text ->
            sendLock.withLock { sendPayload(B64Url.encode(cipher.seal(text.encodeToByteArray()))) }
        }

        suspend fun receive(payload: String) = channel.receive(cipher.open(B64Url.decode(payload)).decodeToString())

        companion object {
            suspend fun open(host: FakeCavCodeHost, keys: RemoteKeyPair, clientKey: String, sendPayload: suspend (String) -> Unit) =
                Encrypted(host, RemoteCrypto.hostCipher(keys, B64Url.decode(clientKey)), sendPayload)
        }
    }

    private suspend fun handle(ch: HostChannel, m: TunnelMessage) {
        when (m) {
            is TunnelMessage.Req -> {
                val (status, body) = try {
                    route(m)
                } catch (e: Exception) {
                    500 to buildJsonObject { put("_tag", "UnknownError"); put("message", e.message ?: "error") }
                }
                ch.send(TunnelMessage.Res(m.id, status, body))
            }
            is TunnelMessage.Sub -> {
                if (m.path != "/api/event") {
                    ch.send(TunnelMessage.Res(m.id, 403, buildJsonObject { put("_tag", "ForbiddenError"); put("message", "not allowed") }))
                    return
                }
                val types = (m.query["types"] as? JsonArray)?.map { (it as JsonPrimitive).content }?.toSet()
                lock.withLock { subs += Sub(ch, m.id, types) }
                ch.send(TunnelMessage.Evt(m.id, envelope("server.connected", buildJsonObject { put("stream", "fake") }, location = null)))
            }
            is TunnelMessage.Unsub -> {
                lock.withLock { subs.removeAll { it.channel === ch && it.id == m.id } }
                ch.send(TunnelMessage.End(m.id, "unsub"))
            }
            else -> Unit
        }
    }

    private suspend fun route(r: TunnelMessage.Req): Pair<Int, JsonElement> {
        lock.withLock { requests += "${r.method} ${r.path}" }
        val p = r.path.removePrefix("/api/").split('/')
        fun q(k: String) = (r.query[k] as? JsonPrimitive)?.content
        fun ok(body: JsonElement) = 200 to body
        fun data(body: JsonElement) = 200 to buildJsonObject { put("data", body) }
        val noContent = 204 to JsonNull
        fun notFound(tag: String) = 404 to buildJsonObject { put("_tag", tag); put("message", "not found") }
        return when {
            // tests only: a body of `bytes` characters, fragmented on the way (512 KiB slices)
            r.method == "GET" && r.path == "/api/test/large" -> {
                val n = (r.query["bytes"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                ok(buildJsonObject { put("data", "L".repeat(n)) })
            }
            r.method == "GET" && r.path == "/api/info" -> ok(buildJsonObject { put("version", version); put("pid", 4242); putJsonObject("paths") { put("tmp", "/tmp") } })
            r.method == "GET" && r.path == "/api/project" -> ok(JsonArray(projects.map { json.encodeToJsonElement(com.bitlakelab.cavchat.cavcode.api.Project.serializer(), it) }))
            r.method == "GET" && r.path == "/api/session/active" -> {
                val ids = lock.withLock { running.keys.toList() }
                data(buildJsonObject { ids.forEach { putJsonObject(it) { put("type", "running") } } })
            }
            r.method == "GET" && r.path == "/api/session" -> {
                val dir = q("directory")
                val list = lock.withLock { sessions.values.mapNotNull { it.info } }.filter { dir == null || it.location.directory == dir }
                    .sortedByDescending { it.time.updated }
                ok(buildJsonObject { put("data", json.encodeToJsonElement(ListSerializer(SessionInfo.serializer()), list)); putJsonObject("cursor") {} })
            }
            r.method == "POST" && r.path == "/api/session" -> {
                val body = r.body as JsonObject
                val dir = ((body["location"] as JsonObject)["directory"] as JsonPrimitive).content
                val project = projects.firstOrNull { dir.startsWith(it.canonical) } ?: return 403 to buildJsonObject { put("_tag", "ForbiddenError"); put("message", "unknown directory") }
                val id = (body["id"] as? JsonPrimitive)?.content ?: CavCodeApi.newId("ses_", descending = true)
                val t = now()
                val info = SessionInfo(
                    id, projectID = project.id, agent = "build", model = com.bitlakelab.cavchat.cavcode.api.ModelRef("qwen3-coder-30b"),
                    location = com.bitlakelab.cavchat.cavcode.api.Location(dir),
                    time = com.bitlakelab.cavchat.cavcode.api.SessionTime(created = t, updated = t),
                )
                lock.withLock { sessions.getOrPut(id) { SessionView(info = info) } }
                publish("session.created", id, dir, buildJsonObject { put("sessionID", id); put("projectID", project.id) })
                data(json.encodeToJsonElement(SessionInfo.serializer(), info))
            }
            r.method == "GET" && r.path == "/api/agent" -> ok(buildJsonObject {
                putJsonObject("location") { put("directory", q("location[directory]") ?: "") }
                putJsonArray("data") {
                    add(agent("build", "Writes and runs code in the project", "primary"))
                    add(agent("plan", "Plans changes without editing files", "primary"))
                    add(agent("general", "A helper for searches", "subagent"))
                }
            })
            r.method == "GET" && r.path == "/api/model" -> ok(buildJsonObject {
                putJsonObject("location") { put("directory", q("location[directory]") ?: "") }
                putJsonArray("data") {
                    add(model("qwen3-coder-30b", "Qwen3 Coder 30B", "qwen3"))
                    add(model("gemma-3-12b", "Gemma 3 12B", "gemma3"))
                }
            })
            r.method == "GET" && r.path == "/api/model/default" -> ok(buildJsonObject { put("data", model("qwen3-coder-30b", "Qwen3 Coder 30B", "qwen3")) })
            p.size >= 2 && p[0] == "session" -> {
                val sid = p[1]
                val view = lock.withLock { sessions[sid] } ?: return notFound("SessionNotFoundError")
                val dir = view.info!!.location.directory
                when {
                    p.size == 2 && r.method == "GET" -> data(json.encodeToJsonElement(SessionInfo.serializer(), view.info!!))
                    p.size == 3 && p[2] == "message" && r.method == "GET" -> {
                        val limit = q("limit")?.toIntOrNull() ?: 50
                        val newestFirst = view.messages.reversed().take(limit)
                        ok(buildJsonObject {
                            put("data", json.encodeToJsonElement(ListSerializer(Message.serializer()), newestFirst))
                            putJsonObject("cursor") {}
                        })
                    }
                    p.size == 3 && p[2] == "inbox" -> data(JsonArray(emptyList()))
                    p.size == 3 && p[2] == "permission" -> data(json.encodeToJsonElement(ListSerializer(PermissionRequest.serializer()), view.permissions))
                    p.size == 3 && p[2] == "form" -> data(json.encodeToJsonElement(ListSerializer(FormInfo.serializer()), view.forms))
                    p.size == 3 && p[2] == "agent" -> {
                        val agent = ((r.body as JsonObject)["agent"] as JsonPrimitive).content
                        publish("session.agent.selected", sid, dir, buildJsonObject { put("sessionID", sid); put("agent", agent) })
                        noContent
                    }
                    p.size == 3 && p[2] == "model" -> {
                        val model = (r.body as JsonObject)["model"]!!
                        publish("session.model.selected", sid, dir, buildJsonObject { put("sessionID", sid); put("model", model) })
                        noContent
                    }
                    p.size == 3 && p[2] == "prompt" && r.method == "POST" -> {
                        val body = r.body as JsonObject
                        val text = (body["text"] as JsonPrimitive).content
                        val mid = (body["id"] as? JsonPrimitive)?.content ?: CavCodeApi.newId("msg_")
                        startTurn(sid, dir, mid, text)
                        data(buildJsonObject {
                            put("id", mid); put("sessionID", sid); put("type", "user"); put("delivery", "steer")
                            putJsonObject("time") { put("created", now()) }
                            putJsonObject("payload") { put("text", text) }
                        })
                    }
                    p.size == 3 && p[2] == "interrupt" -> {
                        val job = lock.withLock { running.remove(sid) }
                        job?.cancel()
                        if (job != null) {
                            // as CavCode does: what was waiting on the user is withdrawn, and tools still open fail
                            for (pr in view.permissions) {
                                publish("permission.replied", sid, dir, buildJsonObject { put("sessionID", sid); put("requestID", pr.id); put("reply", "reject") })
                            }
                            for (f in view.forms) publish("form.cancelled", sid, dir, buildJsonObject { put("id", f.id); put("sessionID", sid) })
                            lock.withLock { sessions[sid] }?.messages.orEmpty().filter { it.type == "assistant" }.forEach { m ->
                                m.content.filter { it.type == "tool" && it.state?.status !in setOf("completed", "error") }.forEach { t ->
                                    publish(
                                        "session.tool.failed", sid, dir,
                                        buildJsonObject {
                                            put("sessionID", sid); put("assistantMessageID", m.id); put("id", t.id); put("executed", false)
                                            putJsonObject("error") { put("type", "aborted"); put("message", "Interrupted") }
                                        },
                                    )
                                }
                            }
                            publish("session.execution.interrupted", sid, dir, buildJsonObject { put("sessionID", sid); put("reason", "user") })
                        }
                        ok(buildJsonObject { put("interrupted", job != null) })
                    }
                    p.size == 5 && p[2] == "permission" && p[4] == "reply" -> {
                        val rid = p[3]
                        if (view.permissions.none { it.id == rid }) return notFound("PermissionNotFoundError")
                        val decision = ((r.body as JsonObject)["decision"] as JsonPrimitive).content
                        publish("permission.replied", sid, dir, buildJsonObject { put("sessionID", sid); put("requestID", rid); put("reply", decision) })
                        lock.withLock { waits.remove(rid) }?.complete(r.body as JsonObject)
                        noContent
                    }
                    p.size == 5 && p[2] == "form" && p[4] == "reply" -> {
                        val fid = p[3]
                        if (view.forms.none { it.id == fid }) return notFound("FormNotFoundError")
                        val answer = (r.body as JsonObject)["answer"] as JsonObject
                        publish("form.replied", sid, dir, buildJsonObject { put("id", fid); put("sessionID", sid); put("answer", answer) })
                        lock.withLock { waits.remove(fid) }?.complete(answer)
                        noContent
                    }
                    p.size == 4 && p[2] == "form" && r.method == "DELETE" -> {
                        val fid = p[3]
                        publish("form.cancelled", sid, dir, buildJsonObject { put("id", fid); put("sessionID", sid) })
                        lock.withLock { waits.remove(fid) }?.complete(JsonObject(emptyMap()))
                        noContent
                    }
                    else -> 403 to buildJsonObject { put("_tag", "ForbiddenError"); put("message", "not in the allowlist") }
                }
            }
            else -> 403 to buildJsonObject { put("_tag", "ForbiddenError"); put("message", "not in the allowlist") }
        }
    }

    /** Publishes an event to every subscriber and applies it to the host's own copy of the session. */
    suspend fun publish(type: String, sessionId: String?, directory: String?, data: JsonObject) {
        val env = envelope(type, data, directory)
        val targets = lock.withLock {
            if (sessionId != null) {
                sessions[sessionId]?.let { v ->
                    val applied = SessionReducer.apply(v, RemoteEvent.of(env)!!)
                    sessions[sessionId] = applied.copy(stale = false, info = applied.info?.copy(time = applied.info!!.time.copy(updated = now())))
                }
            }
            subs.filter { it.types == null || type in it.types || type == "server.connected" }.toList()
        }
        for (s in targets) runCatching { s.channel.send(TunnelMessage.Evt(s.id, env)) }
    }

    private fun envelope(type: String, data: JsonObject, location: String?): JsonObject = buildJsonObject {
        put("id", CavCodeApi.newId("evt_"))
        put("type", type)
        put("created", now())
        location?.let { putJsonObject("location") { put("directory", it) } }
        put("data", data)
    }

    // -----------------------------------------------------------------------------------------
    // The scripted turn
    // -----------------------------------------------------------------------------------------

    private suspend fun startTurn(sid: String, dir: String, inboxId: String, text: String) {
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                turn(sid, dir, inboxId, text)
            } finally {
                lock.withLock { if (running[sid] === coroutineContext[Job]) running.remove(sid) }
            }
        }
        lock.withLock { running[sid] = job }
        job.start()
    }

    private suspend fun turn(sid: String, dir: String, inboxId: String, text: String) {
        fun d(vararg pairs: Pair<String, Any?>) = buildJsonObject {
            put("sessionID", sid)
            for ((k, v) in pairs) when (v) {
                null -> Unit
                is String -> put(k, v)
                is Number -> put(k, v)
                is Boolean -> put(k, v)
                is JsonElement -> put(k, v)
                else -> put(k, v.toString())
            }
        }
        val item = buildJsonObject { put("type", "user"); put("delivery", "steer"); putJsonObject("payload") { put("text", text) } }
        publish("session.inbox.enqueued", sid, dir, d("inboxID" to inboxId, "item" to item))
        publish("session.inbox.delivered", sid, dir, d("inboxID" to inboxId))
        publish("session.execution.started", sid, dir, d())
        val mid = CavCodeApi.newId("msg_")
        val model = buildJsonObject { put("id", "qwen3-coder-30b"); put("providerID", "cavs") }
        publish("session.step.started", sid, dir, d("assistantMessageID" to mid, "agent" to "build", "model" to model, "started" to now()))

        suspend fun stream(kind: String, ordinal: Int, full: String) {
            publish("session.$kind.started", sid, dir, d("assistantMessageID" to mid, "ordinal" to ordinal))
            for (piece in full.chunked(12)) {
                delay(step)
                publish("session.$kind.delta", sid, dir, d("assistantMessageID" to mid, "ordinal" to ordinal, "delta" to piece))
            }
            publish("session.$kind.ended", sid, dir, d("assistantMessageID" to mid, "ordinal" to ordinal, "text" to full))
        }

        stream("reasoning", 0, "The user wants: \"${text.take(60)}\". I should check the working tree before changing anything.")
        stream("text", 0, "Let me look at the state of the repository first.")

        // a shell tool that needs permission
        val callId = "call_" + CavCodeApi.newId("").takeLast(10)
        val input = buildJsonObject { put("command", "git status --short"); put("description", "Show changed files") }
        publish("session.tool.input.started", sid, dir, d("assistantMessageID" to mid, "id" to callId, "name" to "shell"))
        publish("session.tool.input.ended", sid, dir, d("assistantMessageID" to mid, "id" to callId, "text" to input.toString()))
        val rid = CavCodeApi.newId("per_")
        val waitPermission = CompletableDeferred<JsonObject>()
        lock.withLock { waits[rid] = waitPermission }
        publish(
            "permission.asked", sid, dir,
            d(
                "id" to rid, "action" to "shell",
                "resources" to buildJsonArray { add("git status --short") },
                "save" to buildJsonArray { add("git status*") },
                "source" to buildJsonObject { put("type", "tool"); put("messageID", mid); put("id", callId) },
            ),
        )
        val decision = (waitPermission.await()["decision"] as? JsonPrimitive)?.content
        if (decision == "reject") {
            publish(
                "session.tool.failed", sid, dir,
                d("assistantMessageID" to mid, "id" to callId, "executed" to false, "error" to buildJsonObject { put("type", "permission.rejected"); put("message", "You rejected this command.") }),
            )
        } else {
            publish("session.tool.called", sid, dir, d("assistantMessageID" to mid, "id" to callId, "input" to input, "executed" to true))
            delay(step * 4)
            publish(
                "session.tool.success", sid, dir,
                d(
                    "assistantMessageID" to mid, "id" to callId, "executed" to true,
                    "content" to buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", " M src/login/Redirect.kt\n M src/login/LoginScreen.kt\n?? notes.md") }) },
                ),
            )
        }

        var choice: String? = null
        if ("?" in text || "ask" in text.lowercase()) {
            val fid = CavCodeApi.newId("frm_")
            val waitForm = CompletableDeferred<JsonObject>()
            lock.withLock { waits[fid] = waitForm }
            publish(
                "form.created", sid, dir,
                buildJsonObject {
                    putJsonObject("form") {
                        put("id", fid); put("sessionID", sid); put("title", "Question")
                        putJsonObject("metadata") { put("kind", "question") }
                        putJsonArray("fields") {
                            add(buildJsonObject {
                                put("key", "q0"); put("title", "Approach"); put("type", "string"); put("custom", true)
                                put("description", "How should I fix the redirect?")
                                putJsonArray("options") {
                                    add(buildJsonObject { put("value", "Keep the session"); put("label", "Keep the session"); put("description", "Redirect back after sign-in") })
                                    add(buildJsonObject { put("value", "Start over"); put("label", "Start over"); put("description", "Always land on the home page") })
                                }
                            })
                        }
                    }
                },
            )
            choice = (waitForm.await()["q0"] as? JsonPrimitive)?.content
        }

        val answer = buildString {
            append("I found two changed files under `src/login`.")
            if (choice != null) append(" You chose **$choice**, so here is the change:") else append(" Here is the fix:")
            append("\n\n```kotlin\nfun redirectAfterLogin(next: String?) =\n    next?.takeIf { it.startsWith(\"/\") } ?: \"/home\"\n```\n\n")
            append("- Only same-site paths are followed\n- Anything else lands on `/home`")
        }
        stream("text", 1, answer)
        publish(
            "session.step.ended", sid, dir,
            d("assistantMessageID" to mid, "finish" to "stop", "cost" to 0, "tokens" to buildJsonObject { put("input", 812); put("output", 164); put("reasoning", 40); putJsonObject("cache") { put("read", 0); put("write", 0) } }),
        )
        publish("session.execution.succeeded", sid, dir, d())
    }

    private fun historyOf(sid: String, t: Long): List<Message> = json.decodeFromJsonElement(
        ListSerializer(Message.serializer()),
        buildJsonArray {
            add(buildJsonObject { put("id", "msg_0001"); put("type", "user"); put("text", "The login page sends me to /home even when I came from /settings. Can you fix it?"); putJsonObject("time") { put("created", t) } })
            add(buildJsonObject {
                put("id", "msg_0002"); put("type", "assistant"); put("agent", "build"); put("finish", "stop")
                putJsonObject("model") { put("id", "qwen3-coder-30b"); put("providerID", "cavs") }
                putJsonObject("time") { put("created", t + 1_000); put("completed", t + 20_000) }
                putJsonArray("content") {
                    add(buildJsonObject { put("type", "reasoning"); put("text", "The redirect target is dropped somewhere between the login form and the callback.") })
                    add(buildJsonObject {
                        put("type", "tool"); put("id", "call_read1"); put("name", "read")
                        putJsonObject("time") { put("created", t + 2_000) }
                        putJsonObject("state") {
                            put("status", "completed")
                            putJsonObject("input") { put("filePath", "src/login/Redirect.kt") }
                            putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", "fun redirectAfterLogin() = \"/home\"") }) }
                        }
                    })
                    add(buildJsonObject { put("type", "text"); put("text", "`redirectAfterLogin` ignores the `next` parameter. I'll pass it through and keep only same-site paths.") })
                }
            })
            add(buildJsonObject { put("id", "msg_0003"); put("type", "idle"); put("outcome", "succeeded"); putJsonObject("time") { put("created", t + 20_001) } })
        },
    ).also { require(sid.isNotEmpty()) }

    private fun project(id: String, dir: String, name: String?, active: Long) = com.bitlakelab.cavchat.cavcode.api.Project(
        id, dir, name = name, vcs = "git", time = com.bitlakelab.cavchat.cavcode.api.ProjectTime(created = active - 1_000_000, updated = active, active = active),
    )

    private fun agent(id: String, description: String, mode: String) = buildJsonObject {
        put("id", id); put("name", id); put("description", description); put("mode", mode); put("hidden", false)
    }

    private fun model(id: String, name: String, family: String) = buildJsonObject {
        put("id", id); put("providerID", "cavs"); put("name", name); put("family", family); put("enabled", true); put("status", "active")
        putJsonObject("capabilities") { put("tools", true); putJsonArray("input") { add("text") }; putJsonArray("output") { add("text") } }
        putJsonObject("limit") { put("context", 32768); put("output", 8192) }
    }
}
