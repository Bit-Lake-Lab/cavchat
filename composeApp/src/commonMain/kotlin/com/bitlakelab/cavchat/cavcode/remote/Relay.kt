package com.bitlakelab.cavchat.cavcode.remote

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One WebSocket to the relay, as text messages (the transport is replaceable in tests). */
interface RelaySocket {
    /** Text messages as they arrive; closed when the socket ends. */
    val incoming: ReceiveChannel<String>

    /**
     * Throws [RelayClosed] once the socket has ended, never a CancellationException: callers tell
     * their own cancellation apart from a socket that went away by that.
     */
    suspend fun send(text: String)

    suspend fun close(code: Int = 1000, reason: String = "")

    /** The close code the socket ended with, once [incoming] is closed (null: no close frame). */
    suspend fun closeCode(): Int?
}

/** Opens client sockets to the account's hosts. */
fun interface RelayTransport {
    /** Throws [RelayRefused] when the relay refuses the upgrade or cannot be reached. */
    suspend fun connect(hostId: String): RelaySocket
}

/** The relay did not open the socket: [status] is the HTTP status when there was one. */
class RelayRefused(val status: Int?, message: String) : Exception(message)

/** A send on a socket that has ended. */
class RelayClosed(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The relay's own messages around the encrypted data (cavchat-cloud docs/API.md). */
object RelayMessages {
    fun hello(publicKey: ByteArray) = buildJsonObject { put("type", "hello"); put("public_key", B64Url.encode(publicKey)) }.toString()
    fun data(payload: ByteArray, channel: String? = null) = buildJsonObject {
        put("type", "data"); channel?.let { put("channel", it) }; put("payload", B64Url.encode(payload))
    }.toString()
    const val PING = """{"type":"ping"}"""
    const val PONG = """{"type":"pong"}"""

    fun parse(text: String): JsonObject = Tunnel.json.parseToJsonElement(text).jsonObject
    fun type(o: JsonObject): String? = (o["type"] as? JsonPrimitive)?.content
    fun string(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content

    /** The relay's close codes. */
    const val SESSION_ENDED = 4401
    const val HOST_LEFT = 4404
    const val NOT_ALLOWED = 4400
    const val TIMEOUT = 4408
    const val CHANNEL_CLOSED = 4410
    const val RESTARTING = 1001
    const val TOO_BIG = 1009

    /** The longest payload a message may carry (characters of base64url). */
    const val MAX_PAYLOAD = 1_048_448
}
