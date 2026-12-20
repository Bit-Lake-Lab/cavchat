package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.RelayMessages
import com.bitlakelab.cavchat.cavcode.remote.RelayRefused
import com.bitlakelab.cavchat.cavcode.remote.RelaySocket
import com.bitlakelab.cavchat.cavcode.remote.RelayTransport
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.RemoteKeyPair
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import com.bitlakelab.cavchat.cavcode.remote.TunnelMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The relay, in memory: client sockets to one [FakeCavCodeHost] whose key is [hostKeys]. Frames
 * are encrypted and decrypted for real; [refuse] makes the next upgrades fail. With [direct], the
 * host also speaks `cavcode-path/1` through it; [features] go in `opened`.
 */
class InMemoryRelay(
    private val host: FakeCavCodeHost,
    private val hostKeys: RemoteKeyPair,
    private val direct: FakeDirectHost? = null,
    private val features: List<String> = emptyList(),
    private val irohRelays: List<String> = emptyList(),
) : RelayTransport {
    var refuse: RelayRefused? = null
    val sockets = mutableListOf<Socket>()
    var connects = 0

    override suspend fun connect(hostId: String): RelaySocket {
        connects++
        refuse?.let { throw it }
        return Socket("ch_${connects}").also { sockets += it }
    }

    inner class Socket(val channelId: String) : RelaySocket {
        private val toClient = Channel<String>(Channel.UNLIMITED)
        private var code: Int? = null
        private var hostSide: FakeCavCodeHost.Encrypted? = null
        private var endpoint: FakeDirectHost.RelayEndpoint? = null
        private var open: (suspend (ByteArray) -> ByteArray)? = null
        private var sendFailure: (() -> Throwable)? = null
        val sentByClient = mutableListOf<String>()

        /** The tunnel messages the client sent on this socket, decrypted (with [direct] only). */
        val tunnelFromClient = mutableListOf<TunnelMessage?>()

        override val incoming: ReceiveChannel<String> = toClient

        override suspend fun send(text: String) {
            sendFailure?.let { throw it() }
            sentByClient += text
            val m = RelayMessages.parse(text)
            when (RelayMessages.type(m)) {
                "hello" -> {
                    val key = RelayMessages.string(m, "public_key")!!
                    val d = direct
                    if (d == null) {
                        hostSide = FakeCavCodeHost.Encrypted.open(host, hostKeys, key) { payload ->
                            toClient.trySend(data(payload))
                        }
                    } else {
                        val cipher = RemoteCrypto.hostCipher(hostKeys, B64Url.decode(key))
                        val sealing = Mutex()
                        open = { cipher.open(it) }
                        endpoint = d.channel(channelId) { part ->
                            sealing.withLock { toClient.trySend(data(B64Url.encode(cipher.seal(part.encodeToByteArray())))) }
                        }
                    }
                    toClient.send(
                        buildJsonObject {
                            put("type", "opened"); put("channel", channelId)
                            if (features.isNotEmpty()) put("features", buildJsonArray { features.forEach { add(JsonPrimitive(it)) } })
                            if (irohRelays.isNotEmpty()) put("iroh_relays", buildJsonArray { irohRelays.forEach { add(JsonPrimitive(it)) } })
                        }.toString(),
                    )
                }
                "data" -> {
                    val payload = RelayMessages.string(m, "payload")!!
                    val e = endpoint
                    if (e != null) {
                        val plain = open!!(B64Url.decode(payload)).decodeToString()
                        tunnelFromClient += Tunnel.decode(plain)
                        e.receive(plain)
                    } else {
                        hostSide!!.receive(payload)
                    }
                }
                "ping" -> toClient.send(RelayMessages.PONG)
            }
        }

        private fun data(payload: String) = buildJsonObject { put("type", "data"); put("channel", channelId); put("payload", payload) }.toString()

        override suspend fun close(code: Int, reason: String) {
            if (this.code == null) this.code = code
            toClient.close()
            hostSide?.channel?.closed()
            endpoint?.closed()
        }

        /**
         * The relay is closing the socket: the host has heard, the client's sends fail with
         * [failure], and the client reads the end only at [drop] (its close frame is on the way).
         */
        suspend fun closing(failure: () -> Throwable) {
            sendFailure = failure
            hostSide?.channel?.closed()
            endpoint?.closed()
        }

        /** The relay ends the socket with [code] (null: the network dropped). */
        suspend fun drop(code: Int?) {
            this.code = code
            toClient.close()
            hostSide?.channel?.closed()
            endpoint?.closed()
        }

        /** A ping from the relay. */
        fun ping() = toClient.trySend(RelayMessages.PING)

        override suspend fun closeCode(): Int? = code
    }
}
