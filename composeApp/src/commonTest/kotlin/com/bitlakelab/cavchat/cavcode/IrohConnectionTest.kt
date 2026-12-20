package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.RemoteCaller
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.ConnectionPath
import com.bitlakelab.cavchat.cavcode.remote.DirectConfig
import com.bitlakelab.cavchat.cavcode.remote.DirectTimings
import com.bitlakelab.cavchat.cavcode.remote.HostLookup
import com.bitlakelab.cavchat.cavcode.remote.IrohOffer
import com.bitlakelab.cavchat.cavcode.remote.IrohPath
import com.bitlakelab.cavchat.cavcode.remote.LanPath
import com.bitlakelab.cavchat.cavcode.remote.PathKind
import com.bitlakelab.cavchat.cavcode.remote.PathMessage
import com.bitlakelab.cavchat.cavcode.remote.Reach
import com.bitlakelab.cavchat.cavcode.remote.RemoteConnection
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import com.bitlakelab.cavchat.p2p.EngineRoute
import com.bitlakelab.cavchat.p2p.FakeEngineBackend
import com.bitlakelab.cavchat.p2p.MemoryStore
import com.bitlakelab.cavchat.p2p.P2pBackendFactory
import com.bitlakelab.cavchat.p2p.P2pEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The iroh path (cavchat-cloud docs/DIRECT.md §4) end to end in memory: the app's connection with
 * its LAN and iroh strategies, the relay with the `iroh` feature, a fake CavCode speaking
 * `cavcode-path/1` and a scripted engine standing in for iroh, with real encryption.
 */
class IrohConnectionTest {
    private val hostEndpoint = "d".repeat(64)
    private val irohRelay = "https://euc1-1.relay.n0.iroh-canary.iroh.link./"

    private class Rig(
        val relay: InMemoryRelay,
        val direct: FakeDirectHost,
        val lan: FakeLan,
        val engine: FakeEngineBackend,
        val enabled: MutableStateFlow<Boolean>,
        val connection: RemoteConnection,
    ) {
        val api = CavCodeApi(RemoteCaller { m, p, q, b -> connection.request(m, p, q, b) })
        val dials get() = engine.calls("dial_path")
        fun stream() = engine.streams.values.last()
    }

    /**
     * [route] is where each dialed connection starts; [hostWaitsForDirect] makes the host hold its
     * switch until the route is direct, as CavCode does.
     */
    private suspend fun TestScope.rig(
        features: List<String> = listOf("path-report", "iroh"),
        lanCandidates: Boolean = false,
        route: () -> EngineRoute = { EngineRoute("direct", "private") },
        timings: DirectTimings = DirectTimings(),
        configure: FakeDirectHost.() -> Unit = {},
    ): Rig {
        val bg = backgroundScope
        val keys = RemoteCrypto.generateKeyPair()
        val host = FakeCavCodeHost(bg)
        val directHost = FakeDirectHost(host, bg).apply {
            if (!lanCandidates) candidates = emptyList()
            iroh = IrohOffer(hostEndpoint, irohRelay, listOf("192.168.0.62:51820", "203.0.113.7:51820"))
            configure()
        }
        val lan = FakeLan(bg).also { it.accept = directHost::accept }
        val backend = FakeEngineBackend(bg)
        backend.onDial = { dial ->
            if (dial.endpointId != hostEndpoint) null
            else FakeEngineBackend.Answer(route()) { hostEnd ->
                val s = backend.streams.values.first { it.hostEnd === hostEnd }
                directHost.accept(hostEnd, from = backend.endpointId) {
                    withTimeoutOrNull(timings.directWait) { while (!s.route.direct) delay(10); true } ?: false
                }
            }
        }
        val engine = P2pEngine(P2pBackendFactory { backend }, MemoryStore(), bg, StandardTestDispatcher(testScheduler))
        val relay = InMemoryRelay(host, keys, directHost, features = features, irohRelays = listOf(irohRelay))
        val listing = RemoteHost("rh_1", name = "MacBook", deviceId = "dev_1", platform = "macos", publicKey = B64Url.encode(keys.publicKey))
        val enabled = MutableStateFlow(true)
        val clock = { testScheduler.currentTime }
        val connection = RemoteConnection(
            listing, relay, { HostLookup.Found(listing) }, bg, now = clock,
            direct = DirectConfig(enabled, listOf(LanPath(lan, timings), IrohPath(engine, timings)), timings, now = clock),
        )
        connection.start()
        return Rig(relay, directHost, lan, backend, enabled, connection)
    }

    private suspend fun Rig.connected() = withTimeout(10.seconds) { connection.state.first { it is RemoteState.Connected } }
    private suspend fun Rig.onDirect() = withTimeout(30.seconds) { connection.path.first { it is ConnectionPath.Direct } } as ConnectionPath.Direct
    private suspend fun Rig.onRelay() = withTimeout(30.seconds) { connection.path.first { it == ConnectionPath.Relay } }
    private suspend fun until(timeoutSeconds: Int = 10, check: () -> Boolean) = withTimeout(timeoutSeconds.seconds) { while (!check()) delay(5) }

    @Test
    fun movesToIrohWhenTheLanIsNotOffered() = runTest {
        val r = rig()
        r.connected()
        assertEquals(ConnectionPath.Direct(PathKind.Iroh, Reach.ThisNetwork), r.onDirect())

        // path.hello lists iroh with this device's endpoint id; the engine started with the relay's iroh relays
        val hello = r.direct.hellos.single()
        assertEquals(listOf(PathKind.Lan, PathKind.Iroh), hello.paths)
        assertEquals(r.engine.endpointId, hello.irohEndpointId)
        val start = r.engine.calls("start").single()
        assertEquals(listOf(irohRelay), start["relays"]!!.jsonArray.map { it.jsonPrimitive.content })

        // the dial carries the offer's hints; the preamble said iroh (the host checks it)
        val dial = r.dials.single()
        assertEquals(hostEndpoint, dial["endpoint_id"]!!.jsonPrimitive.content)
        assertEquals(irohRelay, dial["relay_url"]!!.jsonPrimitive.content)
        assertEquals(2, dial["direct_addrs"]!!.jsonArray.size)

        // and it works there
        assertEquals("0.1.0", r.api.info().version)
        assertTrue(r.direct.receivedOnDirect.contains("req"), r.direct.receivedOnDirect.toString())
        assertTrue(r.engine.calls("write").isNotEmpty())
    }

    @Test
    fun aPublicDirectPathIsTheInternet() = runTest {
        val r = rig(route = { EngineRoute("direct", "public") })
        r.connected()
        assertEquals(ConnectionPath.Direct(PathKind.Iroh, Reach.Internet), r.onDirect())
    }

    @Test
    fun aRelayWithoutTheIrohFeatureGetsNoIroh() = runTest {
        val r = rig(features = listOf("path-report"), lanCandidates = true)
        r.connected()
        assertEquals(PathKind.Lan, r.onDirect().kind)
        assertEquals(PathMessage.Hello(listOf(PathKind.Lan)), r.direct.hellos.single())
        assertTrue(r.engine.calls.isEmpty(), "the engine does not even start")
    }

    @Test
    fun theLanGoesFirstAndIrohIsLeftUnused() = runTest {
        val r = rig(lanCandidates = true)
        r.connected()
        assertEquals(PathKind.Lan, r.onDirect().kind)
        assertEquals(listOf("192.168.0.62:50731"), r.lan.connects)
        // the LAN answered within its 300 ms head start
        assertTrue(r.dials.isEmpty(), r.dials.toString())
    }

    @Test
    fun irohStartsLaterAndWinsWhenTheLanIsSlow() = runTest {
        val r = rig(lanCandidates = true)
        // the LAN candidate does not answer: its attempt waits for the connect timeout
        r.lan.reachable = false
        r.connected()
        val start = testScheduler.currentTime
        assertEquals(PathKind.Iroh, r.onDirect().kind)
        val dialedAt = testScheduler.currentTime - start
        assertTrue(dialedAt in 300..2_000, "iroh started 300 ms after the LAN and won ($dialedAt ms)")
        assertEquals(listOf("192.168.0.62:50731"), r.lan.connects)
        assertEquals(1, r.dials.size)
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun aConnectionThatTurnsDirectInTimeIsUsed() = runTest {
        val r = rig(route = { EngineRoute("relay", null) })
        r.connected()
        until { r.engine.streams.isNotEmpty() }
        delay(4_000)
        assertEquals(ConnectionPath.Relay, r.connection.path.value, "not while through an iroh relay")
        r.stream().route("direct", "private")
        assertEquals(PathKind.Iroh, r.onDirect().kind)
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun aConnectionThatStaysOnAnIrohRelayIsDropped() = runTest {
        val r = rig(route = { EngineRoute("relay", null) })
        r.connected()
        until { r.engine.streams.isNotEmpty() }
        val first = r.stream()
        until(30) { !first.open }
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        assertNull(r.direct.tunnels.single().link)
        // the session still works on the relay, and asks again later (30 s, §3.2)
        assertEquals("0.1.0", r.api.info().version)
        until(60) { r.direct.hellos.size == 2 }
    }

    @Test
    fun aRouteThroughAnIrohRelayForTooLongGoesBackToTheRelay() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        val s = r.stream()
        val tunnel = r.direct.tunnels.single()

        // a short detour through an iroh relay changes nothing
        s.route("relay", null)
        delay(5_000)
        s.route("direct", "private")
        delay(10_000)
        assertEquals(PathKind.Iroh, (r.connection.path.value as ConnectionPath.Direct).kind)

        // one that lasts: a planned switch back, the event stream kept, the host closes the connection
        s.route("relay", null)
        r.onRelay()
        until { tunnel.link == null }
        until { !s.open }
        assertEquals("0.1.0", r.api.info().version)
        assertEquals(1, r.relay.sockets.size, "the relay channel stayed up")
        // and the client asks again later
        until(60) { r.direct.hellos.size == 2 }
    }

    @Test
    fun theHostsSwitchOnTheRelayMayComeBeforeItsAuth() = runTest {
        val r = rig()
        // the host's bytes on the iroh stream (its path.auth) reach the client half a second
        // late, long after its path.switch on the relay
        val slow = CompletableDeferred<Unit>()
        r.engine.holdNewStreams = slow
        r.connected()
        until { r.engine.streams.isNotEmpty() }
        until { r.direct.tunnels.single().link != null }
        delay(500)
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        slow.complete(Unit)
        assertEquals(PathKind.Iroh, r.onDirect().kind)
        assertEquals("0.1.0", r.api.info().version)
        assertTrue(r.direct.lostFromClient.isEmpty(), r.direct.lostFromClient.toString())
    }
}
