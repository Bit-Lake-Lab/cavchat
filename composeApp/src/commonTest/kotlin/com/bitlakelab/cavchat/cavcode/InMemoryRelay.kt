package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.remote.RelayMessages
import com.bitlakelab.cavchat.cavcode.remote.RelayRefused
import com.bitlakelab.cavchat.cavcode.remote.RelaySocket
import com.bitlakelab.cavchat.cavcode.remote.RelayTransport
import com.bitlakelab.cavchat.cavcode.remote.RemoteKeyPair
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The relay, in memory: client sockets to one [FakeCavCodeHost] whose key is [hostKeys]. Frames
 * are encrypted and decrypted for real; [refuse] makes the next upgrades fail.
 */
class InMemoryRelay(private val host: FakeCavCodeHost, private val hostKeys: RemoteKeyPair) : RelayTransport {
    var refuse: RelayRefused? = null
    val sockets = mutableListOf<Socket>()
    var connects = 0

    override suspend fun connect(hostId: String): RelaySocket {
        connects++
        refuse?.let { throw it }
        return Socket("ch_${connects}").also { sockets += it }
    }

    inner class Socket(private val channelId: String) : RelaySocket {
        private val toClient = Channel<String>(Channel.UNLIMITED)
        private var code: Int? = null
        private var hostSide: FakeCavCodeHost.Encrypted? = null
        val sentByClient = mutableListOf<String>()

        override val incoming: ReceiveChannel<String> = toClient

        override suspend fun send(text: String) {
            sentByClient += text
            val m = RelayMessages.parse(text)
            when (RelayMessages.type(m)) {
                "hello" -> {
                    val key = RelayMessages.string(m, "public_key")!!
                    hostSide = FakeCavCodeHost.Encrypted.open(host, hostKeys, key) { payload ->
                        toClient.trySend(buildJsonObject { put("type", "data"); put("channel", channelId); put("payload", payload) }.toString())
                    }
                    toClient.send(buildJsonObject { put("type", "opened"); put("channel", channelId) }.toString())
                }
                "data" -> hostSide!!.receive(RelayMessages.string(m, "payload")!!)
                "ping" -> toClient.send(RelayMessages.PONG)
            }
        }

        override suspend fun close(code: Int, reason: String) {
            if (this.code == null) this.code = code
            toClient.close()
            hostSide?.channel?.closed()
        }

        /** The relay ends the socket with [code] (null: the network dropped). */
        suspend fun drop(code: Int?) {
            this.code = code
            toClient.close()
            hostSide?.channel?.closed()
        }

        /** A ping from the relay. */
        fun ping() = toClient.trySend(RelayMessages.PING)

        override suspend fun closeCode(): Int? = code
    }
}
