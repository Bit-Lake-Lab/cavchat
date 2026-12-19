package com.bitlakelab.cavchat.cavcode.api

import com.bitlakelab.cavchat.cavcode.remote.RemoteResponse
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.random.Random
import kotlin.time.Clock

/** Sends one request to CavCode's API on the computer (the remote channel, or a test's fake). */
fun interface RemoteCaller {
    suspend fun call(method: String, path: String, query: Map<String, JsonElement>, body: JsonElement): RemoteResponse
}

/**
 * CavCode's API as the app uses it, over a remote channel (CavCode docs/remote-api.md §5). The
 * contract is a draft: what it says is confined to this file and [CavCodeModels.kt] and the
 * event reducer, so changes to it stay here.
 */
class CavCodeApi(private val caller: RemoteCaller) {
    private val json = Tunnel.json

    suspend fun info(): HostInfo = get("/api/info", HostInfo.serializer())

    /** The computer's projects, most recently active first. */
    suspend fun projects(): List<Project> = get("/api/project", ListSerializer(Project.serializer()), q("archived" to "false"))

    /** Root sessions of [directory], newest first. */
    suspend fun sessions(directory: String, limit: Int = 50, cursor: String? = null): Page<SessionInfo> =
        get(
            "/api/session", Page.serializer(SessionInfo.serializer()),
            if (cursor != null) q("cursor" to cursor, "limit" to limit.toString())
            else q("directory" to directory, "parentID" to "null", "archived" to "false", "limit" to limit.toString()),
        )

    /** The ids of the sessions that are running now. */
    suspend fun active(): Set<String> =
        (get("/api/session/active", DataOf.serializer(JsonObject.serializer())).data).keys

    suspend fun session(id: String): SessionInfo = get("/api/session/$id", DataOf.serializer(SessionInfo.serializer())).data

    suspend fun createSession(directory: String, agent: String? = null, model: ModelRef? = null): SessionInfo {
        val body = buildJsonObject {
            putJsonObject("location") { put("directory", directory) }
            agent?.let { put("agent", it) }
            model?.let { put("model", json.encodeToJsonElement(ModelRef.serializer(), it)) }
            put("id", newId("ses_", descending = true))
        }
        return send("POST", "/api/session", body, DataOf.serializer(SessionInfo.serializer())).data
    }

    /**
     * The newest [limit] messages, oldest first (the API pages newest first). The page's
     * `cursor.next` is kept only when the page is full: a shorter page has nothing before it.
     */
    suspend fun messages(sessionId: String, limit: Int = 50): Page<Message> =
        messagePage(sessionId, q("order" to "desc", "limit" to limit.toString()), limit)

    /** Older messages from a page's `cursor.next`, oldest first. */
    suspend fun olderMessages(sessionId: String, cursor: String, limit: Int = 50): Page<Message> =
        messagePage(sessionId, q("cursor" to cursor, "limit" to limit.toString()), limit)

    /** A page of messages, each read on its own: one this app cannot read is left out, not the page. */
    private suspend fun messagePage(sessionId: String, query: Map<String, JsonElement>, limit: Int): Page<Message> {
        val body = call("GET", "/api/session/$sessionId/message", query, JsonNull) as? JsonObject ?: return Page()
        val items = (body["data"] as? JsonArray).orEmpty()
        val messages = items.mapNotNull { runCatching { json.decodeFromJsonElement(Message.serializer(), it) }.getOrNull() }
        val cursor = body["cursor"]?.let { runCatching { json.decodeFromJsonElement(Cursor.serializer(), it) }.getOrNull() }
        val next = cursor?.next?.takeIf { items.size >= limit }
        return Page(messages.reversed(), cursor?.copy(next = next))
    }

    suspend fun inbox(sessionId: String): List<InboxItem> =
        get("/api/session/$sessionId/inbox", DataOf.serializer(ListSerializer(InboxItem.serializer()))).data

    suspend fun permissions(sessionId: String): List<PermissionRequest> =
        get("/api/session/$sessionId/permission", DataOf.serializer(ListSerializer(PermissionRequest.serializer()))).data

    suspend fun forms(sessionId: String): List<FormInfo> =
        get("/api/session/$sessionId/form", DataOf.serializer(ListSerializer(FormInfo.serializer()))).data

    /** Queues a prompt; the agent's work arrives as events. Returns the prompt's message id. */
    suspend fun prompt(sessionId: String, text: String, id: String = newId("msg_")): String {
        val body = buildJsonObject {
            put("id", id)
            put("text", text)
        }
        send("POST", "/api/session/$sessionId/prompt", body, JsonElement.serializer())
        return id
    }

    /** Stops the running turn; queued prompts stay. */
    suspend fun interrupt(sessionId: String) {
        call("POST", "/api/session/$sessionId/interrupt", q("resume" to "true"), JsonNull)
    }

    suspend fun cancelQueued(sessionId: String, inboxId: String) {
        call("DELETE", "/api/session/$sessionId/inbox/$inboxId", emptyMap(), JsonNull)
    }

    /** `once`, `always` or `reject`. */
    suspend fun replyPermission(sessionId: String, requestId: String, decision: String, message: String? = null) {
        val body = buildJsonObject {
            put("decision", decision)
            message?.takeIf { it.isNotBlank() }?.let { put("message", it) }
        }
        call("POST", "/api/session/$sessionId/permission/$requestId/reply", emptyMap(), body)
    }

    /** Answers a form: field key to a string, or a list of strings for a multiselect. */
    suspend fun replyForm(sessionId: String, formId: String, answer: Map<String, Any>) {
        val body = buildJsonObject {
            putJsonObject("answer") {
                for ((k, v) in answer) when (v) {
                    is List<*> -> put(k, kotlinx.serialization.json.JsonArray(v.map { JsonPrimitive(it.toString()) }))
                    is Boolean -> put(k, v)
                    is Number -> put(k, v)
                    else -> put(k, v.toString())
                }
            }
        }
        call("POST", "/api/session/$sessionId/form/$formId/reply", emptyMap(), body)
    }

    suspend fun dismissForm(sessionId: String, formId: String) {
        call("DELETE", "/api/session/$sessionId/form/$formId", emptyMap(), JsonNull)
    }

    suspend fun agents(directory: String): List<AgentInfo> =
        get("/api/agent", LocationData.serializer(ListSerializer(AgentInfo.serializer())), location(directory)).data.orEmpty()

    suspend fun models(directory: String): List<ModelInfo> =
        get("/api/model", LocationData.serializer(ListSerializer(ModelInfo.serializer())), location(directory)).data.orEmpty()

    suspend fun defaultModel(directory: String): ModelInfo? =
        get("/api/model/default", LocationData.serializer(ModelInfo.serializer()), location(directory)).data

    suspend fun selectAgent(sessionId: String, agent: String) {
        call("POST", "/api/session/$sessionId/agent", emptyMap(), buildJsonObject { put("agent", agent) })
    }

    suspend fun selectModel(sessionId: String, model: ModelRef) {
        call("POST", "/api/session/$sessionId/model", emptyMap(), buildJsonObject { put("model", json.encodeToJsonElement(ModelRef.serializer(), model)) })
    }

    private fun location(directory: String) = q("location[directory]" to directory)

    private fun q(vararg pairs: Pair<String, String>): Map<String, JsonElement> = Tunnel.query(*pairs)

    private suspend fun <T> get(path: String, serializer: KSerializer<T>, query: Map<String, JsonElement> = emptyMap()): T =
        json.decodeFromJsonElement(serializer, call("GET", path, query, JsonNull))

    private suspend fun <T> send(method: String, path: String, body: JsonElement, serializer: KSerializer<T>): T =
        json.decodeFromJsonElement(serializer, call(method, path, emptyMap(), body))

    private suspend fun call(method: String, path: String, query: Map<String, JsonElement>, body: JsonElement): JsonElement {
        val r = caller.call(method, path, query, body)
        if (!r.ok) {
            val o = r.body as? JsonObject
            val tag = (o?.get("_tag") as? JsonPrimitive)?.content.orEmpty()
            val message = (o?.get("message") as? JsonPrimitive)?.content
                ?: (r.body as? JsonPrimitive)?.content
                ?: "CavCode answered ${r.status}."
            throw CavCodeApiException(r.status, tag, message)
        }
        return r.body
    }

    companion object {
        private const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        private var lastMs = 0L
        private var counter = 0

        /**
         * An id in CavCode's format (its `schema/src/identifier.ts`): [prefix] and 26 characters,
         * 12 hex digits of milliseconds × 4096 + a counter, then 14 random base-62 characters.
         * Messages sort oldest first; sessions ([descending]) newest first, the time bits inverted.
         */
        fun newId(prefix: String, descending: Boolean = false, nowMs: Long = Clock.System.now().toEpochMilliseconds()): String {
            val n = synchronizedCounter(nowMs)
            val current = nowMs * 0x1000L + n
            val value = if (descending) current.inv() else current
            val time = (0 until 6).joinToString("") { i -> ((value shr (40 - 8 * i)) and 0xff).toString(16).padStart(2, '0') }
            val rand = (0 until 14).map { CHARS[Random.nextInt(62)] }.joinToString("")
            return prefix + time + rand
        }

        private fun synchronizedCounter(nowMs: Long): Int {
            if (nowMs != lastMs) {
                lastMs = nowMs
                counter = 0
            }
            return ++counter
        }
    }
}
