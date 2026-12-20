package com.bitlakelab.cavchat.cavcode.local

import com.bitlakelab.cavchat.account.AccountProfile
import com.bitlakelab.cavchat.account.CloudApiException
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.account.IssuedCertificate
import com.bitlakelab.cavchat.cavcode.FakeCavCodeHost
import com.bitlakelab.cavchat.cavcode.FakeDirectHost
import com.bitlakelab.cavchat.cavcode.FakeLocalHost
import com.bitlakelab.cavchat.cavcode.hostPeer
import com.bitlakelab.cavchat.cavcode.remote.LocalClientInfo
import com.bitlakelab.cavchat.cavcode.remote.LocalDial
import com.bitlakelab.cavchat.cavcode.remote.LocalHostInfo
import com.bitlakelab.cavchat.cavcode.testCertificate
import com.bitlakelab.cavchat.p2p.FakeEngineBackend
import com.bitlakelab.cavchat.p2p.MemoryStore
import com.bitlakelab.cavchat.p2p.P2pBackendFactory
import com.bitlakelab.cavchat.p2p.P2pEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Browsing for the account's computers and opening local sessions with them (DIRECT.md §5.3–§5.5). */
class LocalNetworkTest {
    private val start = 1_766_100_000L
    private val hostLocal = "f".repeat(64)

    private class Guard : MulticastGuard {
        var held = 0
        override fun acquire() { held++ }
        override fun release() { held-- }
    }

    private class Api : CertificateApi {
        var issued = 0
        var revocationFetches = 0

        /** What fetching the revocation list throws, when set (the account API down, or offline). */
        var revocationsFail: Exception? = null
        override suspend fun issue(proof: String): IssuedCertificate {
            issued++
            return IssuedCertificate(testCertificate(), "2026-12-26T00:00:00Z", "disc-key")
        }
        override suspend fun revocations(): List<String> {
            revocationFetches++
            revocationsFail?.let { throw it }
            return emptyList()
        }
    }

    private class Rig(
        val network: LocalNetwork,
        val engine: P2pEngine,
        val backend: FakeEngineBackend,
        val api: Api,
        val store: MemoryStore,
        val guard: Guard,
        val enabled: MutableStateFlow<Boolean>,
        val account: MutableStateFlow<AccountState>,
        val host: FakeLocalHost,
    )

    private fun TestScope.rig(): Rig {
        val bg = backgroundScope
        val backend = FakeEngineBackend(bg)
        val engine = P2pEngine(P2pBackendFactory { backend }, MemoryStore(), bg, StandardTestDispatcher(testScheduler))
        val api = Api()
        val store = MemoryStore()
        val identity = LocalIdentity(engine, api, store, TrustAnchors.PRODUCTION, { "ses_phone" }, { start * 1000 + testScheduler.currentTime })
        val guard = Guard()
        val enabled = MutableStateFlow(true)
        val account = MutableStateFlow<AccountState>(AccountState.SignedIn(AccountProfile(null, null, null)))
        val host = FakeLocalHost(FakeDirectHost(FakeCavCodeHost(bg), bg))
        backend.onDialLocal = { dial ->
            if (dial.endpointId != hostLocal) null
            else FakeEngineBackend.LocalAnswer(hostPeer()) { end -> host.serve(end, "local") }
        }
        val network = LocalNetwork(
            engine, identity, EngineBrowser(guard), enabled, account,
            info = { LocalClientInfo("Pixel 9", "android") }, scope = bg, now = { testScheduler.currentTime },
        )
        return Rig(network, engine, backend, api, store, guard, enabled, account, host)
    }

    private suspend fun until(check: () -> Boolean) = withTimeout(10.seconds) { while (!check()) delay(5) }

    private suspend fun Rig.session(deviceId: String = "dev_1", listed: Boolean = false) =
        (network.open(deviceId, listed) as? LocalDial.Opened)?.session

    private suspend fun Rig.found(dev: String = "dev_1") {
        backend.peerFound(hostLocal, "MacBook", dev, listOf("192.168.0.62:4000"))
        until { network.computers.value.isNotEmpty() }
    }

    private suspend fun Rig.browsing() {
        network.acquire()
        until { backend.browsing }
    }

    @Test
    fun browsesOnlyWhileSomethingUsesItInTheForeground() = runTest {
        val r = rig()
        delay(1_000)
        assertTrue(r.backend.calls("browse_start").isEmpty(), "nothing uses it yet")

        r.browsing()
        assertEquals(1, r.guard.held)
        assertEquals(1, r.api.issued)

        r.network.onBackground()
        until { !r.backend.browsing }
        assertEquals(0, r.guard.held)
        r.network.onForeground()
        until { r.backend.browsing }

        r.enabled.value = false
        until { !r.backend.browsing }
        r.enabled.value = true
        until { r.backend.browsing }

        r.network.release()
        until { !r.backend.browsing }
        assertEquals(0, r.guard.held)
    }

    @Test
    fun foundComputersAreOnePerDevice() = runTest {
        val r = rig()
        r.browsing()
        r.backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("192.168.0.62:4000"))
        until { r.network.computers.value.isNotEmpty() }
        assertEquals(listOf(FoundComputer(hostLocal, "MacBook", "dev_1", listOf("192.168.0.62:4000"))), r.network.computers.value)
        assertTrue(r.network.isNearby("dev_1"))

        // its next hour's endpoint replaces it; the old one leaving does not take the computer away
        val next = "a".repeat(64)
        r.backend.peerFound(next, "MacBook", "dev_1", listOf("192.168.0.62:4001"))
        until { r.network.computers.value.single().endpointId == next }
        r.backend.peerLost(hostLocal)
        delay(100)
        assertEquals(next, r.network.computers.value.single().endpointId)
        r.backend.peerLost(next)
        until { r.network.computers.value.isEmpty() }
    }

    @Test
    fun stoppingForgetsWhatWasFound() = runTest {
        val r = rig()
        r.browsing()
        r.backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("192.168.0.62:4000"))
        until { r.network.computers.value.isNotEmpty() }
        r.network.release()
        until { r.network.computers.value.isEmpty() }
    }

    @Test
    fun aSessionDialsTheFoundEndpointOnItsPrivateAddresses() = runTest {
        val r = rig()
        r.browsing()
        r.backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("203.0.113.7:4000", "[fe80::1]:4000", "192.168.0.62:4000"))
        until { r.network.computers.value.isNotEmpty() }
        // the list fetched when browsing started is fresh for a minute
        delay(LocalTiming().revocationsFresh + 1_000)
        val fetched = r.api.revocationFetches

        val session = assertNotNull(r.session())
        assertEquals(LocalHostInfo("MacBook", "/work/app", "0.2.4", "dev_1"), session.host)
        val dial = r.backend.calls("dial_local").single()
        assertEquals(hostLocal, dial["endpoint_id"]!!.jsonPrimitive.content)
        assertEquals(listOf("192.168.0.62:4000"), dial["addrs"]!!.jsonArray.map { it.jsonPrimitive.content })
        // the revocation list is fetched again before a session
        assertTrue(r.api.revocationFetches > fetched)
        until { r.host.infos.isNotEmpty() }
        assertEquals("android", r.host.infos.single()["platform"]!!.jsonPrimitive.content)
    }

    @Test
    fun aHostWhoseCertificateIsNotTheComputerAskedForIsRefused() = runTest {
        val r = rig()
        r.browsing()
        r.backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("192.168.0.62:4000"))
        until { r.network.computers.value.isNotEmpty() }

        r.backend.onDialLocal = { FakeEngineBackend.LocalAnswer(hostPeer(dev = "dev_2")) {} }
        assertEquals(LocalDial.Failed, r.network.open("dev_1", listed = false))
        until { r.backend.streams.values.last().closedWith == 2L }

        r.backend.onDialLocal = { FakeEngineBackend.LocalAnswer(hostPeer(role = "client")) {} }
        assertEquals(LocalDial.Failed, r.network.open("dev_1", listed = false))
        until { r.backend.streams.values.last().closedWith == 2L }

        // the engine checks the account; the client does too
        r.backend.onDialLocal = { FakeEngineBackend.LocalAnswer(hostPeer(acct = "acct_2")) {} }
        assertEquals(LocalDial.Failed, r.network.open("dev_1", listed = false))
        until { r.backend.streams.values.last().closedWith == 2L }
    }

    @Test
    fun nothingOpensWhenNotFoundOffOrSignedOut() = runTest {
        val r = rig()
        r.browsing()
        assertEquals(LocalDial.Failed, r.network.open("dev_1", listed = true), "not found")
        r.backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("203.0.113.7:4000"))
        until { r.network.computers.value.isNotEmpty() }
        assertEquals(LocalDial.Failed, r.network.open("dev_1", listed = true), "no private address")

        r.backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("192.168.0.62:4000"))
        r.enabled.value = false
        assertEquals(LocalDial.Failed, r.network.open("dev_1", listed = true), "setting off")
        assertTrue(r.backend.calls("dial_local").isEmpty())
    }

    @Test
    fun turningTheSettingOffEndsOpenSessions() = runTest {
        val r = rig()
        r.browsing()
        r.backend.peerFound(hostLocal, "MacBook", "dev_1", listOf("192.168.0.62:4000"))
        until { r.network.computers.value.isNotEmpty() }
        assertNotNull(r.session())
        val stream = r.backend.streams.values.last()
        assertTrue(stream.open)

        r.enabled.value = false
        until { !stream.open }
        until { r.network.computers.value.isEmpty() }
    }

    @Test
    fun signingOutForgetsTheCertificateAndStops() = runTest {
        val r = rig()
        r.browsing()
        assertNotNull(r.store.value)
        r.account.value = AccountState.SignedOut()
        until { r.backend.calls("local_clear").isNotEmpty() }
        until { !r.backend.browsing }
        assertNull(r.store.value)
        assertEquals(0, r.guard.held)
        assertEquals(LocalDial.Failed, r.network.open("dev_1", listed = true))
    }

    @Test
    fun aComputerTheAccountDoesNotListNeedsAFreshListWhileTheAccountAnswers() = runTest {
        val r = rig()
        r.browsing()
        r.found()
        delay(LocalTiming().revocationsFresh + 1_000)
        r.api.revocationsFail = CloudApiException(503, "unavailable", "try later")

        assertEquals(LocalDial.Unchecked, r.network.open("dev_1", listed = false))
        assertTrue(r.backend.calls("dial_local").isEmpty(), "no dial without the check")
        assertTrue(r.network.staleDials.value.isEmpty())

        // a computer the account lists, while the relay is out of reach: the last list, recorded
        assertNotNull(r.session(listed = true))
        val stale = r.network.staleDials.value.single()
        assertEquals("dev_1", stale.deviceId)
        assertEquals(RevocationFetch.Refused, stale.why)
        assertTrue(stale.listed)
        assertTrue(stale.listFetchedAt!! in start * 1000..start * 1000 + 1_000, "the list fetched when browsing started")
    }

    @Test
    fun offlineTheLastListIsUsedAndTheDialIsRecorded() = runTest {
        val r = rig()
        r.browsing()
        r.found()
        delay(LocalTiming().revocationsFresh + 1_000)
        r.api.revocationsFail = IllegalStateException("no route to host")

        assertNotNull(r.session(listed = false))
        val stale = r.network.staleDials.value.single()
        assertEquals(RevocationFetch.Unreachable, stale.why)
        assertEquals(false, stale.listed)
        assertTrue(stale.listFetchedAt!! in start * 1000..start * 1000 + 1_000)
    }

    @Test
    fun aListFetchedWithinAMinuteIsFreshAndNotRecorded() = runTest {
        val r = rig()
        r.browsing()
        r.found()
        val fetched = r.api.revocationFetches
        assertNotNull(r.session(listed = false))
        assertEquals(fetched, r.api.revocationFetches)
        assertTrue(r.network.staleDials.value.isEmpty())
    }

    @Test
    fun recordsWithIdsThatCannotBeOnesAreIgnored() = runTest {
        val r = rig()
        r.browsing()
        r.backend.peerFound(hostLocal, "MacBook", "dev:1", listOf("192.168.0.62:4000"))
        r.backend.peerFound(hostLocal, "MacBook", "dev/1", listOf("192.168.0.62:4000"))
        r.backend.peerFound(hostLocal, "MacBook", "d".repeat(65), listOf("192.168.0.62:4000"))
        r.backend.peerFound("not-an-endpoint", "MacBook", "dev_1", listOf("192.168.0.62:4000"))
        r.backend.peerFound("a".repeat(64), "Mac\u0007Book " + "x".repeat(100), "dev_2", listOf("192.168.0.62:4000"))
        until { r.network.computers.value.isNotEmpty() }
        val only = r.network.computers.value.single()
        assertEquals("dev_2", only.deviceId)
        assertEquals(LocalNetwork.MAX_NAME, only.name.length)
        assertTrue(only.name.startsWith("MacBook x"))
    }

    @Test
    fun anEngineThatStartsAgainGetsTheCertificateAndBrowsesAgain() = runTest {
        val r = rig()
        r.browsing()
        val browses = r.backend.calls("browse_start").size
        // the iroh path wants the relay's relays: nothing is open, so the engine starts again
        r.engine.startWithRelays(listOf("https://relay.example.com"))
        until { r.backend.calls("browse_start").size > browses && r.backend.browsing }
        assertNotNull(r.backend.certificate, "the stored certificate went to the new engine")
        assertEquals(1, r.api.issued, "without asking the account for another")
    }
}
