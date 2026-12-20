package com.bitlakelab.cavchat.cavcode.remote

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** The ways a channel's traffic can travel (cavchat-cloud docs/DIRECT.md). */
enum class PathKind(val wire: String, val preambleType: Byte) {
    /** Through the relay, as every channel starts. */
    Relay("relay", 0),

    /** A TCP connection on the local network (§3.5). */
    Lan("lan", 0x01),

    /** A stream over iroh's QUIC, provided by the p2p engine (§4); not offered by this client yet. */
    Iroh("iroh", 0x03);

    val direct: Boolean get() = this != Relay

    companion object {
        fun of(wire: String?): PathKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** A host address an offer lists for [PathKind.Lan]; IPv6 without brackets. */
data class LanCandidate(val host: String, val port: Int)

/** The host's iroh endpoint in an offer (§4.2), for the engine's path in phase 2. */
data class IrohOffer(val endpointId: String, val relayUrl: String?, val directAddrs: List<String>)

/**
 * Bytes that must never reach a log: an offer's id and secret, keys. Immutable (copied in and
 * out), compared in constant time, and printed as a placeholder.
 */
class SecretBytes(bytes: ByteArray) {
    private val value = bytes.copyOf()
    val size: Int get() = value.size

    fun bytes(): ByteArray = value.copyOf()

    override fun equals(other: Any?): Boolean = other is SecretBytes && constantTimeEquals(value, other.value)
    override fun hashCode(): Int = size
    override fun toString(): String = "SecretBytes(${value.size} bytes)"
}

/** Equal length and content, in time that does not depend on where they differ. */
fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var diff = 0
    for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
    return diff == 0
}

/**
 * The `cavcode-path/1` tunnel messages (DIRECT.md §3.1): sent inside the channel like `req` and
 * `evt`, so every path carries them encrypted. Each has `v: 1`; a message of another version is
 * not decoded (ignored, like any kind this client does not know).
 */
sealed interface PathMessage : TunnelMessage {
    /** client → host: the paths this client may use (with `iroh`, its endpoint id); asks for an offer. */
    data class Hello(val paths: List<PathKind>, val irohEndpointId: String? = null) : PathMessage

    /** host → client: a single-use offer (§3.2). */
    data class Offer(
        val offer: SecretBytes,
        val secret: SecretBytes,
        val expiresIn: Int,
        val lan: List<LanCandidate>,
        val iroh: IrohOffer? = null,
    ) : PathMessage

    /** host → client: no offer (`disabled`, `unavailable`, `busy`, or a reason not known yet). */
    data class Refused(val reason: String) : PathMessage

    /** Both: the sender's last message on its current path in this direction (§3.6). */
    data class Switch(val path: PathKind, val conn: String? = null) : PathMessage

    /** Both: the direct connection [conn] died; the sender writes on the relay again (§3.7). */
    data class Lost(val conn: String, val reason: String) : PathMessage

    /** client → host: the first message on a new relay channel, to keep a direct path (§3.8). */
    data class Resume(val offer: SecretBytes, val proof: ByteArray) : PathMessage {
        override fun equals(other: Any?) = other is Resume && offer == other.offer && proof.contentEquals(other.proof)
        override fun hashCode() = offer.hashCode()
        override fun toString() = "Resume(…)"
    }

    /** host → client: the answer to [Resume]. */
    data class Resumed(val ok: Boolean) : PathMessage

    /** Both, first frame each way on a direct connection: `client` or `host`. */
    data class Auth(val role: String) : PathMessage

    /** Both, direct only: keepalive (§3.7). */
    data object Ping : PathMessage
    data object Pong : PathMessage

    companion object {
        const val VERSION = 1
        const val ROLE_CLIENT = "client"
        const val ROLE_HOST = "host"

        /** The kinds this file knows, all starting with `path.`. */
        fun isPathKind(t: String?): Boolean = t != null && t.startsWith("path.")

        internal fun encode(m: PathMessage): JsonObject = buildJsonObject {
            fun head(t: String) { put("t", t); put("v", VERSION) }
            when (m) {
                is Hello -> {
                    head("path.hello")
                    put("paths", buildJsonArray { m.paths.forEach { add(JsonPrimitive(it.wire)) } })
                    m.irohEndpointId?.let { id -> put("iroh", buildJsonObject { put("endpoint_id", id) }) }
                }
                is Offer -> {
                    head("path.offer")
                    put("offer", B64Url.encode(m.offer.bytes()))
                    put("secret", B64Url.encode(m.secret.bytes()))
                    put("expires_in", m.expiresIn)
                    put("lan", buildJsonArray { m.lan.forEach { c -> add(buildJsonObject { put("host", c.host); put("port", c.port) }) } })
                    m.iroh?.let { i ->
                        put("iroh", buildJsonObject {
                            put("endpoint_id", i.endpointId)
                            put("relay_url", i.relayUrl)
                            put("direct_addrs", buildJsonArray { i.directAddrs.forEach { add(JsonPrimitive(it)) } })
                        })
                    }
                }
                is Refused -> { head("path.offer"); put("refused", m.reason) }
                is Switch -> { head("path.switch"); put("path", m.path.wire); m.conn?.let { put("conn", it) } }
                is Lost -> { head("path.lost"); put("conn", m.conn); put("reason", m.reason) }
                is Resume -> { head("path.resume"); put("offer", B64Url.encode(m.offer.bytes())); put("proof", B64Url.encode(m.proof)) }
                is Resumed -> { head("path.resumed"); put("ok", m.ok) }
                is Auth -> { head("path.auth"); put("role", m.role) }
                Ping -> head("path.ping")
                Pong -> head("path.pong")
            }
        }

        /** The message in [o] (whose `t` starts with `path.`), or null for another version or a malformed one. */
        internal fun decode(o: JsonObject): PathMessage? = runCatching {
            if ((o["v"] as? JsonPrimitive)?.intOrNull != VERSION) return null
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun bytes(k: String) = str(k)?.let { SecretBytes(B64Url.decode(it)) }
            when (str("t")) {
                "path.hello" -> Hello(
                    (o["paths"] as? JsonArray).orEmpty().mapNotNull { PathKind.of((it as? JsonPrimitive)?.content) },
                    ((o["iroh"] as? JsonObject)?.get("endpoint_id") as? JsonPrimitive)?.content,
                )
                "path.offer" -> {
                    val refused = str("refused")
                    if (refused != null) {
                        Refused(refused)
                    } else {
                        Offer(
                            offer = bytes("offer") ?: return null,
                            secret = bytes("secret") ?: return null,
                            expiresIn = (o["expires_in"] as? JsonPrimitive)?.intOrNull ?: 60,
                            lan = (o["lan"] as? JsonArray).orEmpty().mapNotNull { e ->
                                val c = e as? JsonObject ?: return@mapNotNull null
                                val host = (c["host"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                                val port = (c["port"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                                LanCandidate(host, port)
                            },
                            iroh = (o["iroh"] as? JsonObject)?.let { i ->
                                val id = (i["endpoint_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@let null
                                IrohOffer(
                                    endpointId = id,
                                    relayUrl = (i["relay_url"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                                    directAddrs = (i["direct_addrs"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
                                )
                            },
                        )
                    }
                }
                "path.switch" -> Switch(PathKind.of(str("path")) ?: return null, str("conn"))
                "path.lost" -> Lost(str("conn") ?: return null, str("reason").orEmpty())
                "path.resume" -> Resume(bytes("offer") ?: return null, B64Url.decode(str("proof") ?: return null))
                "path.resumed" -> Resumed((o["ok"] as? JsonPrimitive)?.booleanOrNull ?: false)
                "path.auth" -> Auth(str("role") ?: return null)
                "path.ping" -> Ping
                "path.pong" -> Pong
                else -> null
            }
        }.getOrNull()
    }
}
