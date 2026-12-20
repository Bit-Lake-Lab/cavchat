package com.bitlakelab.cavchat.cavcode.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * What a tunnel session runs on besides any direct path: a channel through the relay (§3), or a
 * local session's stream (§5.4), which offers no direct paths. [send] writes one tunnel message or
 * fragment.
 */
internal interface TunnelChannel : RelaySender {
    val id: String

    /** The relay's features (DIRECT.md §2.1); none on a local session. */
    val features: Set<String>

    /** The iroh relays the relay hands out with `iroh` (§2.1); none on a local session. */
    val irohRelays: List<String>

    /** Ends the channel: the session on it cannot go on. */
    suspend fun close()
}

/**
 * One open `cavcode-remote/1` channel through the relay (cavchat-cloud docs/CAVCODE.md §4): the
 * socket, its cipher, and what the relay said in `opened` — its [features] and, with `iroh`, the
 * [irohRelays] to use (DIRECT.md §2.1; unknown features are ignored).
 */
@OptIn(ExperimentalAtomicApi::class)
internal class RelayChannel private constructor(
    override val id: String,
    val socket: RelaySocket,
    private val cipher: FrameCipher,
    override val features: Set<String>,
    override val irohRelays: List<String>,
) : TunnelChannel {
    private val sending = Mutex()

    override suspend fun close() = socket.close(1000, "")

    /** Seals one tunnel message (or fragment) as a `data` message; sealing and sending stay in order. */
    override suspend fun send(part: String) = sending.withLock {
        socket.send(RelayMessages.data(cipher.seal(part.encodeToByteArray())))
    }

    /**
     * Reads until the socket ends: answers the relay's pings, opens each `data` payload and hands
     * its tunnel message and size to [deliver]. A payload that does not open throws (the channel
     * ends, the contract's rule). Pings the relay after [pingEvery] ms and closes the socket after
     * [silenceLimit] ms without a message.
     */
    suspend fun pump(
        scope: CoroutineScope,
        now: () -> Long,
        pingEvery: Long,
        silenceLimit: Long,
        deliver: suspend (TunnelMessage, Int) -> Unit,
    ) {
        val lastSeen = AtomicLong(now())
        val keepalive = scope.launch {
            while (isActive) {
                delay(pingEvery)
                if (now() - lastSeen.load() > silenceLimit) {
                    socket.close(1000, "silent")
                    return@launch
                }
                runCatching { sending.withLock { socket.send(RelayMessages.PING) } }
            }
        }
        try {
            for (text in socket.incoming) {
                lastSeen.store(now())
                next(text)?.let { (m, size) -> deliver(m, size) }
            }
        } finally {
            keepalive.cancel()
        }
    }

    /** The first tunnel message within [timeout] ms (the answer to `path.resume`), or null. */
    suspend fun firstMessage(timeout: Long): TunnelMessage? = withTimeoutOrNull(timeout) {
        for (text in socket.incoming) next(text)?.let { return@withTimeoutOrNull it.first }
        null
    }

    private suspend fun next(text: String): Pair<TunnelMessage, Int>? {
        val m = RelayMessages.parse(text)
        return when (RelayMessages.type(m)) {
            "ping" -> {
                sending.withLock { socket.send(RelayMessages.PONG) }
                null
            }
            "data" -> {
                val payload = RelayMessages.string(m, "payload") ?: return null
                val plain = cipher.open(B64Url.decode(payload)).decodeToString()
                Tunnel.decode(plain)?.let { it to plain.length }
            }
            else -> null
        }
    }

    companion object {
        /**
         * Says `hello` with [keys] and waits up to [timeout] ms for `opened`, answering pings
         * meanwhile. Throws when the relay does not answer.
         */
        suspend fun open(socket: RelaySocket, keys: RemoteKeyPair, hostKey: ByteArray, timeout: Long): RelayChannel {
            socket.send(RelayMessages.hello(keys.publicKey))
            val opened = withTimeoutOrNull(timeout) {
                var found: JsonObject? = null
                while (found == null) {
                    val m = RelayMessages.parse(socket.incoming.receive())
                    when (RelayMessages.type(m)) {
                        "opened" -> found = m
                        "ping" -> socket.send(RelayMessages.PONG)
                    }
                }
                found
            } ?: error("no answer to hello")
            fun strings(key: String) = (opened[key] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            return RelayChannel(
                id = RelayMessages.string(opened, "channel").orEmpty(),
                socket = socket,
                cipher = RemoteCrypto.clientCipher(keys, hostKey),
                features = strings("features").toSet(),
                irohRelays = strings("iroh_relays"),
            )
        }
    }
}
