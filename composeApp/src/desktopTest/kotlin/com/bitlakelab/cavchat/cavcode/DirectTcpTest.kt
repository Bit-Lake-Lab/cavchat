package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.RemoteCaller
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.ConnectionPath
import com.bitlakelab.cavchat.cavcode.remote.DirectConfig
import com.bitlakelab.cavchat.cavcode.remote.DuplexStream
import com.bitlakelab.cavchat.cavcode.remote.HostLookup
import com.bitlakelab.cavchat.cavcode.remote.KtorStreamConnector
import com.bitlakelab.cavchat.cavcode.remote.LanCandidate
import com.bitlakelab.cavchat.cavcode.remote.LanPath
import com.bitlakelab.cavchat.cavcode.remote.PathKind
import com.bitlakelab.cavchat.cavcode.remote.Reach
import com.bitlakelab.cavchat.cavcode.remote.RemoteConnection
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The LAN path over real TCP on this machine: Ktor's sockets on both ends, the preamble, the
 * sealed frames, the switch and a loss when the host's listener closes its connections.
 */
class DirectTcpTest {
    @Test
    fun aSessionMovesToRealTcpAndBack() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val selector = SelectorManager(Dispatchers.IO)
        val server = aSocket(selector).tcp().bind("127.0.0.1", 0)
        try {
            val port = (server.localAddress as InetSocketAddress).port
            val keys = RemoteCrypto.generateKeyPair()
            val host = FakeCavCodeHost(scope)
            val directHost = FakeDirectHost(host, scope).apply { candidates = listOf(LanCandidate("127.0.0.1", port)) }
            val accepted = mutableListOf<io.ktor.network.sockets.Socket>()
            scope.launch {
                while (isActive) {
                    val socket = server.accept()
                    accepted += socket
                    val stream = object : DuplexStream {
                        override val input = socket.openReadChannel()
                        override val output = socket.openWriteChannel(autoFlush = false)
                        override fun close() = socket.close()
                    }
                    launch { directHost.accept(stream) }
                }
            }
            val relay = InMemoryRelay(host, keys, directHost)
            val listing = RemoteHost("rh_1", name = "MacBook", deviceId = "dev_1", platform = "macos", publicKey = B64Url.encode(keys.publicKey))
            val connection = RemoteConnection(
                listing, relay, { HostLookup.Found(listing) }, scope,
                direct = DirectConfig(MutableStateFlow(true), listOf(LanPath(KtorStreamConnector(lazy { selector }), allowLoopback = true))),
            )
            val api = CavCodeApi(RemoteCaller { m, p, q, b -> connection.request(m, p, q, b) })
            connection.start()

            withTimeout(15.seconds) { connection.state.first { it is RemoteState.Connected } }
            assertEquals(ConnectionPath.Direct(PathKind.Lan, Reach.ThisNetwork), withTimeout(15.seconds) { connection.path.first { it is ConnectionPath.Direct } })
            assertEquals("0.1.0", api.info().version)
            val sid = api.createSession(api.projects()[0].canonical).id
            assertEquals(sid, api.session(sid).id)
            assertTrue(directHost.receivedOnDirect.count { it == "req" } >= 4, directHost.receivedOnDirect.toString())
            // a 2.5 MB answer, fragmented, over the socket; the link stays up and answers after it
            val big = connection.request("GET", "/api/test/large", mapOf("bytes" to kotlinx.serialization.json.JsonPrimitive("2500000")))
            assertEquals(2_500_000, ((big.body as kotlinx.serialization.json.JsonObject)["data"] as kotlinx.serialization.json.JsonPrimitive).content.length)
            assertEquals("0.1.0", api.info().version)
            assertTrue(connection.path.value is ConnectionPath.Direct)

            // the computer's side of the TCP connection goes away: back to the relay, still working
            accepted.forEach { it.close() }
            withTimeout(15.seconds) { connection.path.first { it == ConnectionPath.Relay } }
            var info: String? = null
            withTimeout(15.seconds) {
                while (info == null) {
                    info = runCatching { api.info().version }.getOrNull()
                    if (info == null) delay(50)
                }
            }
            assertEquals("0.1.0", info)
            connection.close()
        } finally {
            // the accept loop first, so closing the listener throws into nothing
            scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
            server.close()
            selector.close()
        }
    }
}
