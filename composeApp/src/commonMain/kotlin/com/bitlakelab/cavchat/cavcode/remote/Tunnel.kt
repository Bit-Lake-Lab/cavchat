package com.bitlakelab.cavchat.cavcode.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The plaintext inside a channel (CavCode's docs/remote-api.md §3): requests to the CavCode
 * server's own API and their responses, event streams, and fragments of long messages.
 */
sealed interface TunnelMessage {
    data class Req(val id: Int, val method: String, val path: String, val query: Map<String, JsonElement> = emptyMap(), val body: JsonElement = JsonNull) : TunnelMessage
    data class Res(val id: Int, val status: Int, val body: JsonElement) : TunnelMessage
    data class Sub(val id: Int, val path: String, val query: Map<String, JsonElement> = emptyMap()) : TunnelMessage
    data class Evt(val id: Int, val data: JsonElement) : TunnelMessage
    data class End(val id: Int, val reason: String?) : TunnelMessage
    data class Unsub(val id: Int) : TunnelMessage
    data class Frag(val more: Boolean, val data: String) : TunnelMessage
}

object Tunnel {
    /**
     * Unknown fields ignored; defaults written (a `ModelRef` always carries `providerID`, which
     * CavCode's service requires), nulls left out.
     */
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    fun encode(m: TunnelMessage): String = when (m) {
        is TunnelMessage.Req -> buildJsonObject {
            put("t", "req"); put("id", m.id); put("method", m.method); put("path", m.path)
            put("query", JsonObject(m.query)); put("body", m.body)
        }
        is TunnelMessage.Res -> buildJsonObject { put("t", "res"); put("id", m.id); put("status", m.status); put("body", m.body) }
        is TunnelMessage.Sub -> buildJsonObject {
            put("t", "sub"); put("id", m.id); put("path", m.path)
            if (m.query.isNotEmpty()) put("query", JsonObject(m.query))
        }
        is TunnelMessage.Evt -> buildJsonObject { put("t", "evt"); put("id", m.id); put("data", m.data) }
        is TunnelMessage.End -> buildJsonObject { put("t", "end"); put("id", m.id); m.reason?.let { put("reason", it) } }
        is TunnelMessage.Unsub -> buildJsonObject { put("t", "unsub"); put("id", m.id) }
        is TunnelMessage.Frag -> buildJsonObject { put("t", "frag"); put("more", m.more); put("data", m.data) }
        is PathMessage -> PathMessage.encode(m)
    }.toString()

    /**
     * The message in [text]; null for a kind this client does not know (ignored, as the draft says)
     * and for a `path.*` message of another version.
     */
    fun decode(text: String): TunnelMessage? = decode(json.parseToJsonElement(text).jsonObject)

    /** The message in [o], already parsed (a direct connection checks that a frame is an object). */
    fun decode(o: JsonObject): TunnelMessage? {
        fun int(k: String) = o[k]?.jsonPrimitive?.intOrNull ?: error("tunnel message without $k")
        fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun query() = (o["query"] as? JsonObject)?.toMap().orEmpty()
        return when (str("t")) {
            "req" -> TunnelMessage.Req(int("id"), str("method") ?: "GET", str("path") ?: "/", query(), o["body"] ?: JsonNull)
            "res" -> TunnelMessage.Res(int("id"), int("status"), o["body"] ?: JsonNull)
            "sub" -> TunnelMessage.Sub(int("id"), str("path") ?: "/", query())
            "evt" -> TunnelMessage.Evt(int("id"), o["data"] ?: JsonNull)
            "end" -> TunnelMessage.End(int("id"), str("reason"))
            "unsub" -> TunnelMessage.Unsub(int("id"))
            "frag" -> TunnelMessage.Frag(o["more"]?.jsonPrimitive?.booleanOrNull ?: false, str("data").orEmpty())
            else -> if (PathMessage.isPathKind(str("t"))) PathMessage.decode(o) else null
        }
    }

    /** A query value: one string, or several (repeated keys). */
    fun query(vararg pairs: Pair<String, Any?>): Map<String, JsonElement> = buildMap {
        for ((k, v) in pairs) when (v) {
            null -> Unit
            is String -> put(k, JsonPrimitive(v))
            is Iterable<*> -> put(k, JsonArray(v.map { JsonPrimitive(it.toString()) }))
            else -> put(k, JsonPrimitive(v.toString()))
        }
    }
}

/**
 * The draft's §3.3: a message whose JSON text is over 512 KiB of UTF-8 goes as consecutive
 * `frag` messages, cut on code-point boundaries, never interleaved with anything else. Slices
 * here are measured after JSON escaping, so each `frag` stays within the size with its quotes
 * escaped (the receiver only concatenates, so any slice size is valid).
 */
object Fragments {
    const val MAX_BYTES = 512 * 1024

    /** [text] itself when it is small enough, else its `frag` messages, in order. */
    fun split(text: String, max: Int = MAX_BYTES): List<String> {
        if (utf8Size(text) <= max) return listOf(text)
        val out = mutableListOf<String>()
        var start = 0
        var size = 0
        var i = 0
        while (i < text.length) {
            val cp = if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
            val add = escapedUtf8Size(text, i, cp)
            if (size + add > max && i > start) {
                out += text.substring(start, i)
                start = i
                size = 0
            }
            size += add
            i += cp
        }
        out += text.substring(start)
        return out.mapIndexed { n, slice -> Tunnel.encode(TunnelMessage.Frag(n < out.lastIndex, slice)) }
    }

    fun utf8Size(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            n += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> { i++; 4 }
                else -> 3
            }
            i++
        }
        return n
    }

    private fun escapedUtf8Size(s: String, at: Int, len: Int): Int {
        val c = s[at]
        if (len == 2) return 4
        return when {
            c == '"' || c == '\\' -> 2
            c.code < 0x20 -> 6
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            else -> 3
        }
    }

    /** Joins `frag` messages back into the message they carried. */
    class Reassembler(private val limitBytes: Int = 16 * 1024 * 1024) {
        private val parts = StringBuilder()
        private var size = 0

        /** The whole message once [frag] is the last slice, else null. */
        fun accept(frag: TunnelMessage.Frag): String? {
            size += utf8Size(frag.data)
            check(size <= limitBytes) { "a fragmented message over ${limitBytes / 1024 / 1024} MiB" }
            parts.append(frag.data)
            if (frag.more) return null
            val whole = parts.toString()
            parts.clear()
            size = 0
            return whole
        }

        /** Drops a message whose fragments stopped coming (the path they came on was lost). */
        fun reset() {
            parts.clear()
            size = 0
        }
    }
}
