package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.RemoteCaller
import com.bitlakelab.cavchat.cavcode.api.RemoteEvent
import com.bitlakelab.cavchat.cavcode.api.SessionReducer
import com.bitlakelab.cavchat.cavcode.api.SessionView
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.ConnectionPath
import com.bitlakelab.cavchat.cavcode.remote.DirectConfig
import com.bitlakelab.cavchat.cavcode.remote.DirectTimings
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import com.bitlakelab.cavchat.cavcode.remote.HostLookup
import com.bitlakelab.cavchat.cavcode.remote.LanPath
import com.bitlakelab.cavchat.cavcode.remote.PathKind
import com.bitlakelab.cavchat.cavcode.remote.PathMessage
import com.bitlakelab.cavchat.cavcode.remote.Reach
import com.bitlakelab.cavchat.cavcode.remote.RelayClosed
import com.bitlakelab.cavchat.cavcode.remote.RelayMessages
import com.bitlakelab.cavchat.cavcode.remote.RemoteConnection
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import com.bitlakelab.cavchat.cavcode.remote.RemoteUnavailable
import com.bitlakelab.cavchat.cavcode.remote.TunnelMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Direct connections (cavchat-cloud docs/DIRECT.md §3) end to end in memory: the app's
 * connection, the relay, a fake CavCode that speaks `cavcode-path/1` and a fake local network,
 * with real encryption on every path and the test's virtual clock.
 */
class DirectConnectionTest {
    private class Rig(
        scope: TestScope,
        val relay: InMemoryRelay,
        val host: FakeCavCodeHost,
        val direct: FakeDirectHost,
        val lan: FakeLan,
        val enabled: MutableStateFlow<Boolean>,
        val listed: MutableStateFlow<HostLookup>,
        val connection: RemoteConnection,
    ) {
        val api = CavCodeApi(RemoteCaller { m, p, q, b -> connection.request(m, p, q, b) })
        val events = mutableListOf<RemoteEvent>()
        val connects get() = events.count { it.type == "server.connected" }

        init {
            scope.backgroundScope.launch { connection.events.collect { e -> RemoteEvent.of(e)?.let(events::add) } }
        }

        fun sentOnRelay(socket: Int = relay.sockets.lastIndex) = relay.sockets[socket].tunnelFromClient
    }

    private suspend fun TestScope.rig(timings: DirectTimings = DirectTimings(), configure: FakeDirectHost.() -> Unit = {}): Rig {
        val bg = backgroundScope
        val keys = RemoteCrypto.generateKeyPair()
        val host = FakeCavCodeHost(bg)
        val directHost = FakeDirectHost(host, bg).apply(configure)
        val lan = FakeLan(bg).also { it.accept = directHost::accept }
        val relay = InMemoryRelay(host, keys, directHost, features = listOf("path-report"))
        val listing = RemoteHost("rh_1", name = "MacBook", deviceId = "dev_1", platform = "macos", publicKey = B64Url.encode(keys.publicKey))
        val listed = MutableStateFlow<HostLookup>(HostLookup.Found(listing))
        val enabled = MutableStateFlow(true)
        val clock = { testScheduler.currentTime }
        val connection = RemoteConnection(
            listing, relay, { listed.value }, bg, now = clock,
            direct = DirectConfig(enabled, listOf(LanPath(lan, timings)), timings, now = clock),
        )
        connection.start()
        return Rig(this, relay, host, directHost, lan, enabled, listed, connection)
    }

    private suspend fun Rig.connected() = withTimeout(10.seconds) { connection.state.first { it is RemoteState.Connected } }
    private suspend fun Rig.onDirect() = withTimeout(10.seconds) { connection.path.first { it is ConnectionPath.Direct } }
    private suspend fun Rig.onRelay() = withTimeout(10.seconds) { connection.path.first { it == ConnectionPath.Relay } }
    /** Waits for [check], letting the virtual clock move (backoffs and timers run meanwhile). */
    private suspend fun until(timeoutSeconds: Int = 10, check: () -> Boolean) = withTimeout(timeoutSeconds.seconds) { while (!check()) delay(5) }

    @Test
    fun movesToTheLanAndWorksThere() = runTest {
        val r = rig()
        r.connected()
        assertEquals(ConnectionPath.Direct(PathKind.Lan, Reach.ThisNetwork), r.onDirect())
        assertEquals(listOf("192.168.0.62:50731"), r.lan.connects)

        // subscription first, then path.hello listing only what this client can use; the
        // client's path.switch is its last message on the relay
        val onRelay = r.sentOnRelay(0)
        assertIs<TunnelMessage.Sub>(onRelay[0])
        assertEquals(PathMessage.Hello(listOf(PathKind.Lan)), onRelay[1])
        until { r.sentOnRelay(0).lastOrNull() is PathMessage.Switch }
        val relayCount = r.sentOnRelay(0).size

        // requests, a turn with a permission and a question, all on the direct connection
        assertEquals("0.1.0", r.api.info().version)
        val dir = r.api.projects()[0].canonical
        val sid = r.api.createSession(dir).id
        var view = SessionView(info = r.api.session(sid))
        backgroundScope.launch { r.connection.events.collect { e -> RemoteEvent.of(e)?.let { view = SessionReducer.apply(view, it) } } }
        r.api.prompt(sid, "Please fix the redirect, ask me first?")
        until { view.permissions.isNotEmpty() }
        r.api.replyPermission(sid, view.permissions.single().id, "once")
        until { view.forms.isNotEmpty() }
        r.api.replyForm(sid, view.forms.single().id, mapOf("q0" to "Keep the session"))
        until { !view.running && view.messages.lastOrNull()?.type == "idle" }
        assertTrue("Keep the session" in view.messages[1].content.last().text!!)

        assertEquals(relayCount, r.sentOnRelay(0).size, "nothing more on the relay while switched")
        assertTrue(r.direct.receivedOnDirect.count { it == "req" } >= 6, r.direct.receivedOnDirect.toString())
        assertEquals(1, r.connects)
    }

    @Test
    fun aLargeMessageCrossesTheLanInFragments() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        val big = r.connection.request("GET", "/api/test/large", mapOf("bytes" to JsonPrimitive("2500000")))
        assertEquals(2_500_000, ((big.body as JsonObject)["data"] as JsonPrimitive).content.length)
        assertTrue(r.direct.receivedOnDirect.contains("req"))
        // the link is still alive afterwards: pings answered, more requests on it
        delay(2.minutes)
        assertIs<ConnectionPath.Direct>(r.connection.path.value)
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun aSessionEndingDuringAnAttemptClosesItsConnection() = runTest {
        // the session ends around the moment the host answers path.auth, in every order the
        // scheduler can take: no socket the client opened stays open
        for (offset in 95L..105L) for (turns in 0..4) {
            val r = rig { authDelay = 100 }
            r.connected()
            until { r.lan.pipes.isNotEmpty() }
            delay(offset)
            repeat(turns) { yield() }
            r.connection.close()
            delay(30.seconds)
            assertTrue(r.lan.pipes.all { it.closed }, "offset $offset, turns $turns: ${r.lan.pipes.map { it.closed }}")
        }
    }

    @Test
    fun tooMuchWaitingOnTheRelayLosesTheDirectPath() = runTest {
        val r = rig(DirectTimings(heldLimitBytes = 10_000))
        r.connected()
        r.onDirect()
        until { r.connects == 1 }
        // a host that keeps writing on the relay after its switch: held, then too much
        val tunnel = r.direct.tunnels.single()
        repeat(20) { tunnel.sendOnRelay(Tunnel.encode(TunnelMessage.Res(90_000 + it, 200, JsonPrimitive("x".repeat(1_000))))) }
        r.onRelay()
        until { r.direct.lostFromClient.isNotEmpty() }
        assertEquals("overflow", r.direct.lostFromClient.single().reason)
        until { r.connects == 2 }
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun directMessagesWaitForTheRelaysSwitch() = runTest {
        // the host's path.switch takes 5 s through the relay; its answers on the direct
        // connection must wait for it
        val r = rig { relaySwitchDelay = 5_000 }
        r.connected()
        until { r.direct.tunnels.firstOrNull()?.link != null && r.sentOnRelay(0).lastOrNull() is PathMessage.Switch }
        val start = testScheduler.currentTime
        val answer = async { r.api.info() }
        delay(4_000)
        assertFalse(answer.isCompleted, "held until the relay's switch")
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        assertEquals("0.1.0", answer.await().version)
        assertTrue(testScheduler.currentTime - start >= 4_900, "answered only after the relay's switch")
        r.onDirect()
    }

    @Test
    fun aLostLanFallsBackResetsAndComesBack() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        until { r.connects == 1 }
        // a request in flight when the network goes
        r.direct.swallowDirectRequests = true
        val inFlight = async { runCatching { r.api.info() } }
        until { r.direct.receivedOnDirect.contains("req") }
        r.lan.cut()
        r.onRelay()
        val failure = inFlight.await().exceptionOrNull()
        assertIs<RemoteUnavailable>(failure)
        assertTrue(failure.retryable)
        // events start again (screens read the state again) and requests work on the relay
        until { r.connects == 2 }
        r.direct.swallowDirectRequests = false
        assertEquals("0.1.0", r.api.info().version)
        assertEquals(RemoteState.Connected("ch_1"), r.connection.state.value)

        // a new offer 30 s later, when the network is back
        r.lan.restore()
        val lost = testScheduler.currentTime
        withTimeout(1.minutes) { r.connection.path.first { it is ConnectionPath.Direct } }
        assertTrue(testScheduler.currentTime - lost in 29_000..32_000, "${testScheduler.currentTime - lost}")
        assertEquals(2, r.direct.hellos.size)
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun aSilentLanIsLostAfter45Seconds() = runTest {
        val r = rig { answerPings = false }
        r.connected()
        r.onDirect()
        val since = testScheduler.currentTime
        withTimeout(2.minutes) { r.connection.path.first { it == ConnectionPath.Relay } }
        val after = testScheduler.currentTime - since
        assertTrue(after in 44_000..47_000, "lost after $after ms")
        until { r.direct.lostFromClient.isNotEmpty() }
        assertEquals("silent", r.direct.lostFromClient.single().reason)
        until { r.connects == 2 }
    }

    @Test
    fun aRefusalKeepsTheRelayAndAsksAgainLater() = runTest {
        val r = rig { mode = FakeDirectHost.Mode.Refuse("disabled") }
        r.connected()
        until { r.direct.hellos.size == 1 }
        delay(29_000)
        assertEquals(1, r.direct.hellos.size)
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        assertEquals("0.1.0", r.api.info().version)
        r.direct.mode = FakeDirectHost.Mode.Offer
        withTimeout(5.seconds) { r.connection.path.first { it is ConnectionPath.Direct } }
        assertEquals(2, r.direct.hellos.size)
    }

    @Test
    fun anOlderCavCodeStaysOnTheRelay() = runTest {
        val r = rig { mode = FakeDirectHost.Mode.Silent }
        r.connected()
        until { r.sentOnRelay(0).any { it is PathMessage.Hello } }
        delay(20.minutes)
        r.connection.onNetworkChanged()
        r.connection.resume()
        delay(1.minutes)
        assertEquals(1, r.sentOnRelay(0).count { it is PathMessage.Hello }, "asked once on this channel")
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        assertTrue(r.lan.connects.isEmpty())
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun theRelayDroppingOnALanPathResumes() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        until { r.connects == 1 }
        r.relay.sockets.last().drop(RelayMessages.RESTARTING)
        // the session goes on over the LAN while the relay comes back
        assertEquals("0.1.0", r.api.info().version)
        assertIs<ConnectionPath.Direct>(r.connection.path.value)
        withTimeout(10.seconds) { r.connection.state.first { it == RemoteState.Connected("ch_2") } }
        until { r.direct.resumes.isNotEmpty() }
        assertEquals(listOf(true), r.direct.resumes)
        // path.resume is the first message on the new channel, and nothing subscribes again
        assertIs<PathMessage.Resume>(r.sentOnRelay(1).first())
        assertEquals(1, r.sentOnRelay(1).size)
        assertEquals(1, r.connects)
        assertIs<ConnectionPath.Direct>(r.connection.path.value)
        assertEquals("0.1.0", r.api.info().version)

        // the resumed channel is the control plane again: a later LAN loss falls back to it
        r.lan.cut()
        r.onRelay()
        until { r.connects == 2 }
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun aRefusedResumeStartsAfresh() = runTest {
        val r = rig { refuseResume = true }
        r.connected()
        r.onDirect()
        until { r.connects == 1 }
        r.relay.sockets.last().drop(null)
        until { r.direct.resumes.isNotEmpty() }
        assertEquals(listOf(false), r.direct.resumes)
        // a new session on the new channel: subscribed, then asks for a direct path again
        until { r.connects == 2 }
        r.onDirect()
        val second = r.sentOnRelay(1)
        assertIs<PathMessage.Resume>(second[0])
        assertIs<TunnelMessage.Sub>(second[1])
        assertIs<PathMessage.Hello>(second[2])
        assertEquals(2, r.lan.connects.size)
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun theLanClosingWithTheRelayStartsAfresh() = runTest {
        relayAndLanCloseTogether { RelayClosed("The relay connection closed.") }
    }

    @Test
    fun aCancellationFromAClosedRelaySocketDoesNotStopTheSession() = runTest {
        // what Ktor throws for a send on an ended session (KtorRelayTransport turns it into RelayClosed)
        relayAndLanCloseTogether { CancellationException("WebSocket session is closed.") }
    }

    /**
     * The relay drops this client and CavCode closes the LAN connection with the channel; the LAN's
     * end reaches the app first, so its `path.lost` goes to a socket that already ended ([failure]).
     */
    private suspend fun TestScope.relayAndLanCloseTogether(failure: () -> Throwable) {
        val r = rig()
        r.connected()
        r.onDirect()
        until { r.connects == 1 }
        val socket = r.relay.sockets.last()
        socket.closing(failure)
        r.direct.tunnels.single().dropLink()
        delay(100)
        socket.drop(RelayMessages.TIMEOUT)
        // a fresh channel and a fresh session, back on the LAN
        withTimeout(10.seconds) { r.connection.state.first { it == RemoteState.Connected("ch_2") } }
        r.onDirect()
        until { r.connects == 2 }
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun theHostClosingTheChannelEndsTheDirectPath() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        val first = r.direct.tunnels.single()
        r.relay.sockets.last().drop(RelayMessages.CHANNEL_CLOSED)
        r.onRelay()
        until { first.link == null }
        // a fresh channel, a fresh session
        withTimeout(10.seconds) { r.connection.state.first { it == RemoteState.Connected("ch_2") } }
        assertTrue(r.sentOnRelay(1).none { it is PathMessage.Resume })
    }

    @Test
    fun signingOutEndsTheDirectPath() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        r.listed.value = HostLookup.SignedOut
        r.relay.sockets.last().drop(RelayMessages.SESSION_ENDED)
        withTimeout(5.seconds) { r.connection.state.first { it == RemoteState.SignedOut } }
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        assertFailsWith<RemoteUnavailable> { r.api.info() }
        until { r.direct.tunnels.single().link == null }
    }

    @Test
    fun afterASwitchBackTheHostClosesTheConnection() = runTest {
        // the host counts its own switch as written a moment after it sends it; closing first
        // would look like a loss to it, so the client waits for the host's close
        val r = rig { closeAfterSwitchBack = 300 }
        r.connected()
        r.onDirect()
        val tunnel = r.direct.tunnels.single()
        r.enabled.value = false
        r.onRelay()
        delay(200)
        assertFalse(r.lan.pipes.single().closed, "still open: the host closes it")
        until { tunnel.link == null }
        until { r.lan.pipes.single().closed }
        assertEquals(emptyList(), r.direct.lostToClient, "no loss on the host")
        assertEquals(1, r.connects, "the same event stream")
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun aSwitchBackTheHostStartsIsFollowedAndClosedByTheHost() = runTest {
        val r = rig { closeAfterSwitchBack = 300 }
        r.connected()
        r.onDirect()
        val tunnel = r.direct.tunnels.single()
        tunnel.switchBack()
        r.onRelay()
        delay(200)
        assertFalse(r.lan.pipes.single().closed, "still open: the host closes it")
        until { tunnel.link == null }
        until { r.lan.pipes.single().closed }
        assertEquals(emptyList(), r.direct.lostToClient)
        assertEquals(1, r.connects)
        assertEquals("0.1.0", r.api.info().version)
    }

    @Test
    fun aHostThatTookTheSwitchBackForALossIsSubscribedToAgain() = runTest {
        // the host never closes: the client does after switchBackWait, the host takes that for a
        // loss and resets its tunnel; its path.lost names a connection the client retired
        val r = rig { closeAfterSwitchBack = 60_000 }
        r.connected()
        r.onDirect()
        r.enabled.value = false
        r.onRelay()
        delay(DirectTimings().switchBackWait + 1_000)
        until { r.direct.lostToClient.isNotEmpty() }
        until { r.connects == 2 }
        assertIs<ConnectionPath.Relay>(r.connection.path.value)
        assertEquals("0.1.0", r.api.info().version)
        // and direct comes back when it is turned on again
        r.enabled.value = true
        r.onDirect()
    }

    @Test
    fun turningDirectOffSwitchesBackAndOnAgainReturns() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        val tunnel = r.direct.tunnels.single()
        r.enabled.value = false
        r.onRelay()
        until { tunnel.link == null }
        assertEquals("0.1.0", r.api.info().version)
        assertEquals(1, r.connects, "a planned switch keeps the event stream")
        delay(15.minutes)
        assertEquals(1, r.direct.hellos.size, "no offers while turned off")
        r.enabled.value = true
        r.onDirect()
        assertEquals(2, r.direct.hellos.size)
    }

    @Test
    fun pausingInTheBackgroundClosesTheDirectPath() = runTest {
        val r = rig()
        r.connected()
        r.onDirect()
        val tunnel = r.direct.tunnels.single()
        r.connection.pause()
        withTimeout(5.seconds) { r.connection.state.first { it == RemoteState.Paused } }
        assertEquals(ConnectionPath.Relay, r.connection.path.value)
        until { tunnel.link == null }
        r.connection.resume()
        r.connected()
        r.onDirect()
    }
}
