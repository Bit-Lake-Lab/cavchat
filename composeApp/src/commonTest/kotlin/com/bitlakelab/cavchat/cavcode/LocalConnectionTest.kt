package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.account.AccountProfile
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.account.CloudApiException
import com.bitlakelab.cavchat.account.IssuedCertificate
import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.RemoteCaller
import com.bitlakelab.cavchat.cavcode.local.CertificateApi
import com.bitlakelab.cavchat.cavcode.local.EngineBrowser
import com.bitlakelab.cavchat.cavcode.local.LocalIdentity
import com.bitlakelab.cavchat.cavcode.local.LocalNetwork
import com.bitlakelab.cavchat.cavcode.local.RevocationFetch
import com.bitlakelab.cavchat.cavcode.local.TrustAnchors
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.ConnectionPath
import com.bitlakelab.cavchat.cavcode.remote.HostLookup
import com.bitlakelab.cavchat.cavcode.remote.LocalClientInfo
import com.bitlakelab.cavchat.cavcode.remote.RelayRefused
import com.bitlakelab.cavchat.cavcode.remote.RemoteConnection
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import com.bitlakelab.cavchat.p2p.FakeEngineBackend
import com.bitlakelab.cavchat.p2p.MemoryStore
import com.bitlakelab.cavchat.p2p.P2pBackendFactory
import com.bitlakelab.cavchat.p2p.P2pEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Which path a connection takes (DIRECT.md §5.5) end to end in memory: the relay, the app's local
 * sessions over a scripted engine, and a fake CavCode on both.
 */
class LocalConnectionTest {
    private val hostLocal = "f".repeat(64)

    private class Rig(
        val relay: InMemoryRelay,
        val backend: FakeEngineBackend,
        val network: LocalNetwork,
        val localHost: FakeLocalHost,
        val listing: RemoteHost,
        val scope: TestScope,
    ) {
        lateinit var connection: RemoteConnection
        val api by lazy { CavCodeApi(RemoteCaller { m, p, q, b -> connection.request(m, p, q, b) }) }

        fun connect(host: RemoteHost = listing, lookup: suspend (RemoteHost) -> HostLookup = { HostLookup.Found(listing) }): RemoteConnection {
            connection = RemoteConnection(host, relay, lookup, scope.backgroundScope, now = { scope.testScheduler.currentTime }, local = network)
            connection.start()
            return connection
        }
    }

    private suspend fun TestScope.rig(revocations: suspend () -> List<String> = { emptyList() }): Rig {
        val bg = backgroundScope
        val keys = RemoteCrypto.generateKeyPair()
        val host = FakeCavCodeHost(bg)
        val directHost = FakeDirectHost(host, bg).apply { candidates = emptyList() }
        val relay = InMemoryRelay(host, keys, directHost)
        val backend = FakeEngineBackend(bg)
        val engine = P2pEngine(P2pBackendFactory { backend }, MemoryStore(), bg, StandardTestDispatcher(testScheduler))
        val api = object : CertificateApi {
            override suspend fun issue(proof: String) = IssuedCertificate(testCertificate(), "2026-12-26T00:00:00Z", "disc-key")
            override suspend fun revocations() = revocations()
        }
        val identity = LocalIdentity(engine, api, MemoryStore(), TrustAnchors.PRODUCTION, { "ses_phone" }, { 1_766_100_000_000 + testScheduler.currentTime })
        val network = LocalNetwork(
            engine, identity, EngineBrowser(), MutableStateFlow(true),
            MutableStateFlow(AccountState.SignedIn(AccountProfile(null, null, null))),
            info = { LocalClientInfo("Pixel 9", "android") }, scope = bg, now = { testScheduler.currentTime },
        )
        val localHost = FakeLocalHost(directHost)
        var sessions = 0
        backend.onDialLocal = { dial ->
            if (dial.endpointId != hostLocal) null
            else FakeEngineBackend.LocalAnswer(hostPeer()) { end -> localHost.serve(end, "local_${++sessions}") }
        }
        val listing = RemoteHost("rh_1", name = "MacBook", deviceId = "dev_1", platform = "macos", publicKey = B64Url.encode(keys.publicKey))
        return Rig(relay, backend, network, localHost, listing, this)
    }

    /** The computer shows up on this network. */
    private suspend fun Rig.found() {
        network.acquire()
        until { backend.browsing }
        backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("192.168.0.62:4000"))
        until { network.isNearby("dev_1") }
    }

    private suspend fun until(check: () -> Boolean) = withTimeout(30.seconds) { while (!check()) delay(5) }
    private suspend fun Rig.connected() = withTimeout(30.seconds) { connection.state.first { it is RemoteState.Connected } }

    @Test
    fun anUnreachableRelayWithTheComputerHereOpensALocalSession() = runTest {
        val r = rig()
        r.found()
        r.relay.refuse = RelayRefused(null, "Unable to resolve host")
        r.connect()
        r.connected()
        assertEquals(ConnectionPath.Local, r.connection.path.value)
        assertEquals("0.1.0", r.api.info().version)
        assertEquals(1, r.backend.calls("dial_local").size)
        assertEquals("Pixel 9", r.localHost.infos.single()["name"].toString().trim('"'))
    }

    @Test
    fun aReachableRelayIsUsedEvenWithTheComputerHere() = runTest {
        val r = rig()
        r.found()
        r.connect()
        r.connected()
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        assertEquals("0.1.0", r.api.info().version)
        assertTrue(r.backend.calls("dial_local").isEmpty())
    }

    @Test
    fun aRefusalIsNotAReasonToGoLocal() = runTest {
        val r = rig()
        r.found()
        r.relay.refuse = RelayRefused(401, "Unauthorized")
        r.connect()
        delay(20_000)
        r.relay.refuse = RelayRefused(404, "Not found")
        delay(20_000)
        assertTrue(r.backend.calls("dial_local").isEmpty())
        assertTrue(r.connection.state.value !is RemoteState.Connected)
    }

    @Test
    fun aComputerFoundOnlyHereConnectsWithoutTheRelay() = runTest {
        val r = rig()
        r.found()
        val nearby = RemoteHost(LOCAL_ID_PREFIX + "dev_1", name = "MacBook", deviceId = "dev_1", nearby = true)
        r.connect(nearby) { HostLookup.Failed("offline") }
        r.connected()
        assertEquals(ConnectionPath.Local, r.connection.path.value)
        assertEquals("0.1.0", r.api.info().version)
        assertEquals(0, r.relay.connects)
    }

    @Test
    fun aComputerFoundOnlyHereIsNotOpenedWhileTheAccountAnswersWithoutARevocationList() = runTest {
        val r = rig(revocations = { throw CloudApiException(503, "unavailable", "try later") })
        r.found()
        val nearby = RemoteHost(LOCAL_ID_PREFIX + "dev_1", name = "MacBook", deviceId = "dev_1", nearby = true)
        r.connect(nearby) { HostLookup.Failed("offline") }
        val state = withTimeout(30.seconds) { r.connection.state.first { it is RemoteState.Reconnecting } } as RemoteState.Reconnecting
        assertEquals("Couldn't check this computer with your account.", state.reason)
        assertTrue(r.backend.calls("dial_local").isEmpty())
        assertEquals(0, r.relay.connects)
    }

    @Test
    fun offlineAComputerFoundOnlyHereStillConnects() = runTest {
        val r = rig(revocations = { throw IllegalStateException("Unable to resolve host") })
        r.found()
        val nearby = RemoteHost(LOCAL_ID_PREFIX + "dev_1", name = "MacBook", deviceId = "dev_1", nearby = true)
        r.connect(nearby) { HostLookup.Failed("offline") }
        r.connected()
        assertEquals(ConnectionPath.Local, r.connection.path.value)
        assertEquals(RevocationFetch.Unreachable, r.network.staleDials.value.single().why)
    }

    @Test
    fun whenTheLocalSessionEndsTheRelayIsTriedFirst() = runTest {
        val r = rig()
        r.found()
        r.relay.refuse = RelayRefused(null, "timeout")
        r.connect()
        r.connected()
        assertEquals(ConnectionPath.Local, r.connection.path.value)

        // the internet is back; the local session ends (the computer left the Wi-Fi)
        r.relay.refuse = null
        r.backend.streams.values.last().closeFromHost(0)
        withTimeout(60.seconds) { r.connection.path.first { it == ConnectionPath.Relay } }
        r.connected()
        assertEquals("0.1.0", r.api.info().version)
    }
}
