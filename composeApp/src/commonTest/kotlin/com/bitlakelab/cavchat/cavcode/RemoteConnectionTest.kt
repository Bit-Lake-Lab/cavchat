package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.RemoteCaller
import com.bitlakelab.cavchat.cavcode.api.RemoteEvent
import com.bitlakelab.cavchat.cavcode.api.SessionReducer
import com.bitlakelab.cavchat.cavcode.api.SessionView
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.HostLookup
import com.bitlakelab.cavchat.cavcode.remote.RelayMessages
import com.bitlakelab.cavchat.cavcode.remote.RelayRefused
import com.bitlakelab.cavchat.cavcode.remote.RemoteConnection
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import com.bitlakelab.cavchat.cavcode.remote.RemoteUnavailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** A connection through the in-memory relay to the fake host, with real encryption. */
class RemoteConnectionTest {
    private class Rig(scope: TestScope, val relay: InMemoryRelay, val host: FakeCavCodeHost, val listed: MutableStateFlow<HostLookup>, val connection: RemoteConnection) {
        val api = CavCodeApi(RemoteCaller { m, p, q, b -> connection.request(m, p, q, b) })
        val events = mutableListOf<RemoteEvent>()

        init {
            scope.backgroundScope.launch { connection.events.collect { e -> RemoteEvent.of(e)?.let(events::add) } }
        }
    }

    private suspend fun TestScope.rig(): Rig {
        val bg: CoroutineScope = backgroundScope
        val keys = RemoteCrypto.generateKeyPair()
        val host = FakeCavCodeHost(bg)
        val relay = InMemoryRelay(host, keys)
        val listing = RemoteHost("rh_1", name = "MacBook", deviceId = "dev_1", platform = "macos", publicKey = B64Url.encode(keys.publicKey))
        val listed = MutableStateFlow<HostLookup>(HostLookup.Found(listing))
        val connection = RemoteConnection(listing, relay, { listed.value }, bg)
        return Rig(this, relay, host, listed, connection).also { connection.start() }
    }

    private suspend fun Rig.connected() = withTimeout(10.seconds) { connection.state.first { it is RemoteState.Connected } }

    @Test
    fun aConnectionThatEndsClosesItsRelaySocket() = runTest {
        // closed for good (no screen uses it) or its scope ended: the WebSocket must not stay open
        val r = rig()
        r.connected()
        r.connection.close()
        withTimeout(5.seconds) { while (r.relay.sockets.single().closeCode() == null) delay(10) }
        assertEquals(1000, r.relay.sockets.single().closeCode())

        val keys = RemoteCrypto.generateKeyPair()
        val host = FakeCavCodeHost(backgroundScope)
        val relay = InMemoryRelay(host, keys)
        val listing = RemoteHost("rh_1", name = "MacBook", deviceId = "dev_1", platform = "macos", publicKey = B64Url.encode(keys.publicKey))
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val connection = RemoteConnection(listing, relay, { HostLookup.Found(listing) }, scope)
        connection.start()
        withTimeout(10.seconds) { connection.state.first { it is RemoteState.Connected } }
        scope.cancel()
        withTimeout(5.seconds) { while (relay.sockets.single().closeCode() == null) delay(10) }
        assertEquals(1000, relay.sockets.single().closeCode())
    }

    @Test
    fun connectsSubscribesAndAnswers() = runTest {
        val r = rig()
        r.connected()
        val hello = RelayMessages.parse(r.relay.sockets.single().sentByClient.first())
        assertEquals("hello", RelayMessages.type(hello))
        assertEquals(65, B64Url.decode(RelayMessages.string(hello, "public_key")!!).size)

        assertEquals("0.1.0", r.api.info().version)
        val projects = r.api.projects()
        assertEquals(listOf("cavchat", "website"), projects.map { it.label })
        val sessions = r.api.sessions(projects[0].canonical).data
        assertEquals(listOf("Fix the login redirect", "Add dark mode tests"), sessions.map { it.title })
        val history = r.api.messages(sessions[0].id).data
        assertEquals(listOf("user", "assistant", "idle"), history.map { it.type }, "oldest first")
        assertEquals("read", history[1].content.first { it.type == "tool" }.name)
        assertEquals(listOf("build", "plan"), r.api.agents(projects[0].canonical).filter { it.selectable }.map { it.id })
        assertEquals("qwen3-coder-30b", r.api.models(projects[0].canonical).first().id)
        withTimeout(5.seconds) { while (r.events.none { it.type == "server.connected" }) kotlinx.coroutines.yield() }
    }

    @Test
    fun aTurnStreamsAsksAndFinishes() = runTest {
        val r = rig()
        r.connected()
        val dir = r.api.projects()[0].canonical
        val created = r.api.createSession(dir)
        assertTrue(created.id.startsWith("ses_") && created.id.length == 30, created.id)
        var view = SessionView(info = r.api.session(created.id))
        backgroundScope.launch { r.connection.events.collect { e -> RemoteEvent.of(e)?.let { view = SessionReducer.apply(view, it) } } }

        r.api.prompt(created.id, "Please fix the redirect, ask me first?")
        val permission = withTimeout(10.seconds) { while (view.permissions.isEmpty()) kotlinx.coroutines.yield(); view.permissions.single() }
        assertEquals("shell", permission.action)
        assertEquals(listOf("git status --short"), permission.resources)
        r.api.replyPermission(created.id, permission.id, "once")
        val form = withTimeout(10.seconds) { while (view.forms.isEmpty()) kotlinx.coroutines.yield(); view.forms.single() }
        assertTrue(form.isQuestion)
        assertEquals(2, form.fields.single().options!!.size)
        r.api.replyForm(created.id, form.id, mapOf("q0" to "Keep the session"))
        withTimeout(10.seconds) { while (view.running || view.messages.lastOrNull()?.type != "idle") kotlinx.coroutines.yield() }

        assertEquals(listOf("user", "assistant", "idle"), view.messages.map { it.type })
        val answer = view.messages[1]
        assertEquals(listOf("reasoning", "text", "tool", "text"), answer.content.map { it.type })
        assertEquals("completed", answer.content[2].state!!.status)
        assertTrue("Keep the session" in answer.content[3].text!!, answer.content[3].text)
        assertTrue(view.permissions.isEmpty() && view.forms.isEmpty())

        // what the host keeps matches what the events built
        val fromHost = r.api.messages(created.id).data
        assertEquals(view.messages.map { it.id }, fromHost.map { it.id })
        assertEquals(answer.content.map { it.text }, fromHost[1].content.map { it.text })
    }

    @Test
    fun stopInterruptsTheTurn() = runTest {
        val r = rig()
        r.connected()
        val sid = r.api.createSession(r.api.projects()[0].canonical).id
        var view = SessionView(info = r.api.session(sid))
        backgroundScope.launch { r.connection.events.collect { e -> RemoteEvent.of(e)?.let { view = SessionReducer.apply(view, it) } } }
        r.api.prompt(sid, "go")
        withTimeout(10.seconds) { while (view.permissions.isEmpty()) kotlinx.coroutines.yield() }
        assertEquals(setOf(sid), r.api.active())
        r.api.interrupt(sid)
        withTimeout(10.seconds) { while (view.running) kotlinx.coroutines.yield() }
        assertEquals("interrupted", view.messages.last().outcome)
        assertTrue(r.api.active().isEmpty())
        // the open permission is withdrawn and the open tool fails, here and on the host
        assertTrue(view.permissions.isEmpty())
        assertTrue(r.api.permissions(sid).isEmpty())
        val tool = view.messages.first { it.type == "assistant" }.content.single { it.type == "tool" }
        assertEquals("error", tool.state!!.status)
    }

    @Test
    fun reconnectsAfterALossAndSubscribesAgain() = runTest {
        val r = rig()
        r.connected()
        withTimeout(5.seconds) { while (r.events.count { it.type == "server.connected" } < 1) kotlinx.coroutines.yield() }
        r.relay.sockets.last().drop(RelayMessages.RESTARTING)
        withTimeout(5.seconds) { r.connection.state.first { it is RemoteState.Reconnecting } }
        r.connected()
        assertEquals(2, r.relay.connects)
        withTimeout(5.seconds) { while (r.events.count { it.type == "server.connected" } < 2) kotlinx.coroutines.yield() }
        assertEquals("0.1.0", r.api.info().version, "requests work on the new channel")

        // the network drops (no close frame): reconnects too
        r.relay.sockets.last().drop(null)
        withTimeout(5.seconds) { r.connection.state.first { it is RemoteState.Reconnecting } }
        r.connected()
        assertEquals(3, r.relay.connects)
    }

    @Test
    fun answersTheRelaysPings() = runTest {
        val r = rig()
        r.connected()
        val socket = r.relay.sockets.single()
        socket.ping()
        withTimeout(5.seconds) { while (RelayMessages.PONG !in socket.sentByClient) kotlinx.coroutines.yield() }
    }

    @Test
    fun theHostLeavingWaitsForItToComeBack() = runTest {
        val r = rig()
        r.connected()
        r.listed.value = HostLookup.Gone
        r.relay.sockets.last().drop(RelayMessages.HOST_LEFT)
        withTimeout(5.seconds) { r.connection.state.first { it == RemoteState.HostOffline } }
        assertFailsWith<RemoteUnavailable> { r.api.info() }
        // CavCode registers again: a new host id for the same device
        val again = RemoteHost("rh_2", name = "MacBook", deviceId = "dev_1", platform = "macos", publicKey = r.connection.host.value.publicKey)
        r.listed.value = HostLookup.Found(again)
        r.connection.retryNow()
        r.connected()
        assertEquals("rh_2", r.connection.host.value.id)
    }

    @Test
    fun theSessionEndingStops() = runTest {
        val r = rig()
        r.connected()
        r.listed.value = HostLookup.SignedOut
        r.relay.sockets.last().drop(RelayMessages.SESSION_ENDED)
        withTimeout(5.seconds) { r.connection.state.first { it == RemoteState.SignedOut } }
        val connects = r.relay.connects
        kotlinx.coroutines.delay(60_000)
        assertEquals(connects, r.relay.connects, "no reconnect after sign-out")
    }

    @Test
    fun aRefusedUpgradeAsksTheListWhatChanged() = runTest {
        val r = rig()
        r.connected()
        r.relay.refuse = RelayRefused(404, "gone")
        r.listed.value = HostLookup.Gone
        r.relay.sockets.last().drop(null)
        withTimeout(5.seconds) { r.connection.state.first { it == RemoteState.HostOffline } }
        r.relay.refuse = null
        r.listed.value = HostLookup.Found(r.connection.host.value)
        r.connection.retryNow()
        r.connected()
    }

    @Test
    fun pausedInTheBackground() = runTest {
        val r = rig()
        r.connected()
        r.connection.pause()
        withTimeout(5.seconds) { r.connection.state.first { it == RemoteState.Paused } }
        r.connection.resume()
        r.connected()
        withTimeout(5.seconds) { while (r.events.count { it.type == "server.connected" } < 2) kotlinx.coroutines.yield() }
    }

    @Test
    fun anApiErrorCarriesTheHostsMessage() = runTest {
        val r = rig()
        r.connected()
        val e = assertFailsWith<com.bitlakelab.cavchat.cavcode.api.CavCodeApiException> { r.api.session("ses_nope") }
        assertEquals(404, e.status)
        assertEquals("SessionNotFoundError", e.tag)
        val forbidden = r.connection.request("GET", "/api/pty")
        assertEquals(403, forbidden.status)
        assertEquals("ForbiddenError", ((forbidden.body as kotlinx.serialization.json.JsonObject)["_tag"] as JsonPrimitive).content)
    }

    @Test
    fun idsFollowCavCodesScheme() {
        // the time part as CavCode's schema/src/identifier.ts makes it (counter 1)
        val a = CavCodeApi.newId("msg_", nowMs = 1_766_100_000_000)
        val b = CavCodeApi.newId("msg_", nowMs = 1_766_100_000_001)
        assertEquals(30, a.length)
        assertTrue(a.startsWith("msg_b33c35d00001"), a)
        assertTrue(Regex("^msg_[0-9a-f]{12}[0-9A-Za-z]{14}$").matches(a), a)
        assertTrue(a < b) // messages: oldest first

        val s1 = CavCodeApi.newId("ses_", descending = true, nowMs = 1_766_100_000_005)
        val s2 = CavCodeApi.newId("ses_", descending = true, nowMs = 1_766_100_000_006)
        assertTrue(s1.startsWith("ses_4cc3ca2faffe"), s1)
        assertTrue(s2 < s1) // sessions: newest first
    }
}
