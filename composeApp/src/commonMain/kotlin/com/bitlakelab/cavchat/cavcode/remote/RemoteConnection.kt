package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.cavcode.RemoteHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Clock

/** Where a connection to a computer stands. */
sealed interface RemoteState {
    data object Connecting : RemoteState
    data class Connected(val channel: String) : RemoteState

    /** Lost; tries again at [retryAt] (epoch ms), or now with [RemoteConnection.retryNow]. */
    data class Reconnecting(val attempt: Int, val retryAt: Long, val reason: String) : RemoteState

    /** CavCode turned remote off, or the computer went offline: waits for it to come back. */
    data object HostOffline : RemoteState

    /** The CavChat session ended (signed out here or elsewhere). */
    data object SignedOut : RemoteState

    /** Closed while the app is in the background (mobile); reconnects on return. */
    data object Paused : RemoteState
    data object Closed : RemoteState
}

/** What a lookup of the host in the account's list found. */
sealed interface HostLookup {
    data class Found(val host: RemoteHost) : HostLookup
    data object Gone : HostLookup
    data object SignedOut : HostLookup
    data class Failed(val message: String) : HostLookup
}

/** A request's answer: the HTTP status and the JSON body (null for 204). */
data class RemoteResponse(val status: Int, val body: JsonElement) {
    val ok: Boolean get() = status in 200..299
}

/** The computer cannot be reached right now (not connected, or the channel ended mid-request). */
class RemoteUnavailable(message: String) : Exception(message)

/**
 * One computer, kept connected while a screen needs it: the client socket through the relay,
 * the `cavcode-remote/1` channel in it, requests and their answers, and CavCode's event stream
 * (cavchat-cloud docs/CAVCODE.md §4, CavCode docs/remote-api.md §2–3 and §8).
 *
 * Reconnects with backoff after a network loss or a relay restart, follows the host when CavCode
 * registers again (a new host id for the same device), stops on sign-out. Each new channel
 * subscribes to the event stream again; its first event, `server.connected`, tells screens to
 * read the current state again.
 */
@OptIn(ExperimentalAtomicApi::class)
class RemoteConnection(
    initial: RemoteHost,
    private val transport: RelayTransport,
    /** Finds the host again in the account's list: by id, else by its device (a new registration). */
    private val lookup: suspend (RemoteHost) -> HostLookup,
    private val scope: CoroutineScope,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val eventTypes: List<String> = SESSION_EVENT_TYPES,
) {
    private val _host = MutableStateFlow(initial)
    val host: StateFlow<RemoteHost> = _host.asStateFlow()

    private val _state = MutableStateFlow<RemoteState>(RemoteState.Connecting)
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<JsonObject>(extraBufferCapacity = 512)

    /** The envelopes of `/api/event`, `server.connected` first on every new channel. */
    val events: SharedFlow<JsonObject> = _events.asSharedFlow()

    private val ids = AtomicInt(1)
    private val channel = MutableStateFlow<Link?>(null)
    private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val paused = MutableStateFlow(false)
    private var loop: Job? = null

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch { run() }
    }

    /** Tries again now instead of waiting out the backoff (or the offline poll). */
    fun retryNow() {
        wake.trySend(Unit)
    }

    /** Closes the channel until [resume] (the app went to the background). */
    fun pause() {
        if (paused.value) return
        paused.value = true
        channel.value?.let { ch -> scope.launch { ch.socket.close(1000, "background") } }
    }

    fun resume() {
        if (!paused.value) return
        paused.value = false
        wake.trySend(Unit)
    }

    /** Ends the connection for good; [reason] is the state it is left in ([RemoteState.SignedOut] after a sign-out). */
    fun close(reason: RemoteState = RemoteState.Closed) {
        loop?.cancel()
        loop = null
        channel.value?.let { ch -> scope.launch { ch.socket.close(1000, "closed") } }
        _state.value = reason
    }

    /**
     * Sends one request to CavCode's API on the computer and waits for its answer. Waits up to
     * [connectWait] ms for a channel first; throws [RemoteUnavailable] when there is none.
     */
    suspend fun request(
        method: String,
        path: String,
        query: Map<String, JsonElement> = emptyMap(),
        body: JsonElement = JsonNull,
        connectWait: Long = 15_000,
    ): RemoteResponse {
        val ch = withTimeoutOrNull(connectWait) { channel.filterNotNull().first() }
            ?: throw RemoteUnavailable(unavailableMessage())
        val id = ids.fetchAndAdd(1)
        val answer = CompletableDeferred<RemoteResponse>()
        ch.pending[id] = answer
        try {
            ch.send(Tunnel.encode(TunnelMessage.Req(id, method, path, query, body)))
            return withTimeoutOrNull(REQUEST_TIMEOUT) { answer.await() }
                ?: throw RemoteUnavailable("Your computer did not answer in time.")
        } finally {
            ch.pending.remove(id)
        }
    }

    private fun unavailableMessage(): String = when (state.value) {
        RemoteState.HostOffline -> "Your computer is offline, or CavCode turned remote off."
        RemoteState.SignedOut -> "Sign in again to reach your computer."
        else -> "Can't reach your computer right now."
    }

    private suspend fun run() {
        var attempt = 0
        while (scope.isActive) {
            if (paused.value) {
                _state.value = RemoteState.Paused
                paused.first { !it }
                attempt = 0
            }
            if (attempt == 0) _state.value = RemoteState.Connecting
            when (val end = connectOnce()) {
                End.SignedOut -> {
                    _state.value = RemoteState.SignedOut
                    return
                }
                End.HostGone -> {
                    _state.value = RemoteState.HostOffline
                    if (!awaitHostBack()) return
                    attempt = 0
                }
                End.Paused -> Unit
                is End.Lost -> {
                    attempt = if (end.wasOpen) 1 else attempt + 1
                    val wait = backoff(attempt)
                    _state.value = RemoteState.Reconnecting(attempt, now() + wait, end.reason)
                    sleepOrWake(wait)
                }
            }
        }
    }

    /** Polls the account's list until the host (or its device, registered again) is back. */
    private suspend fun awaitHostBack(): Boolean {
        while (scope.isActive) {
            sleepOrWake(OFFLINE_POLL)
            if (paused.value) return true
            when (val found = lookup(_host.value)) {
                is HostLookup.Found -> {
                    _host.value = found.host
                    return true
                }
                HostLookup.SignedOut -> {
                    _state.value = RemoteState.SignedOut
                    return false
                }
                else -> Unit
            }
        }
        return false
    }

    private suspend fun sleepOrWake(ms: Long) {
        while (wake.tryReceive().isSuccess) Unit
        withTimeoutOrNull(ms) { wake.receive() }
    }

    private sealed interface End {
        data object SignedOut : End
        data object HostGone : End
        data object Paused : End
        data class Lost(val reason: String, val wasOpen: Boolean) : End
    }

    private suspend fun connectOnce(): End {
        val host = _host.value
        val hostKey = try {
            B64Url.decode(host.publicKey).also { require(it.size == 65) }
        } catch (e: Exception) {
            return refreshHost("This computer's key is not valid.")
        }
        val socket = try {
            transport.connect(host.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RelayRefused) {
            return when (e.status) {
                404 -> End.HostGone
                409 -> End.Lost("Too many devices are connected to this computer.", wasOpen = false)
                429 -> End.Lost("Too many attempts; waiting a moment.", wasOpen = false)
                // 401 and a refusal without a status: the account list says what changed
                else -> refreshHost(if (e.status == null) "No connection." else "The connection was refused (${e.status}).")
            }
        } catch (e: Exception) {
            return End.Lost("No connection.", wasOpen = false)
        }
        var opened: Link? = null
        try {
            val keys = RemoteCrypto.generateKeyPair()
            socket.send(RelayMessages.hello(keys.publicKey))
            val channelId = withTimeoutOrNull(HELLO_TIMEOUT) {
                var id: String? = null
                while (id == null) {
                    val m = RelayMessages.parse(socket.incoming.receive())
                    when (RelayMessages.type(m)) {
                        "opened" -> id = RelayMessages.string(m, "channel") ?: ""
                        "ping" -> socket.send(RelayMessages.PONG)
                    }
                }
                id
            } ?: error("no answer to hello")
            val ch = Link(socket, RemoteCrypto.clientCipher(keys, hostKey))
            opened = ch
            channel.value = ch
            _state.value = RemoteState.Connected(channelId)
            if (paused.value) socket.close(1000, "background")
            readLoop(ch)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            socket.close(1000, "")
        } finally {
            channel.value = null
            opened?.fail(RemoteUnavailable("The connection to your computer was lost."))
        }
        if (paused.value) return End.Paused
        val wasOpen = opened != null
        return when (socket.closeCode()) {
            RelayMessages.SESSION_ENDED -> {
                lookup(host) // lets the account notice the ended session and sign out
                End.SignedOut
            }
            RelayMessages.HOST_LEFT -> End.HostGone
            RelayMessages.CHANNEL_CLOSED -> End.Lost("CavCode closed the connection.", wasOpen)
            RelayMessages.RESTARTING -> End.Lost("The relay is restarting.", wasOpen)
            RelayMessages.TIMEOUT -> End.Lost("The connection timed out.", wasOpen)
            else -> if (wasOpen) End.Lost("The connection was lost.", true) else refreshHost("No connection.")
        }
    }

    /** After a refusal: is the host still listed (and under which id)? */
    private suspend fun refreshHost(reason: String): End = when (val found = lookup(_host.value)) {
        is HostLookup.Found -> {
            val changed = found.host.id != _host.value.id || found.host.publicKey != _host.value.publicKey
            _host.value = found.host
            End.Lost(reason, wasOpen = changed)
        }
        HostLookup.Gone -> End.HostGone
        HostLookup.SignedOut -> End.SignedOut
        is HostLookup.Failed -> End.Lost(reason, wasOpen = false)
    }

    private suspend fun readLoop(ch: Link) {
        val lastSeen = AtomicLong(now())
        val keepalive = scope.launch {
            while (isActive) {
                delay(PING_EVERY)
                if (now() - lastSeen.load() > SILENCE_LIMIT) {
                    ch.socket.close(1000, "silent")
                    return@launch
                }
                runCatching { ch.socket.send(RelayMessages.PING) }
            }
        }
        val events = ids.fetchAndAdd(1)
        ch.eventsId = events
        try {
            ch.send(Tunnel.encode(subscription(events)))
            val frags = Fragments.Reassembler()
            for (text in ch.socket.incoming) {
                lastSeen.store(now())
                val m = RelayMessages.parse(text)
                when (RelayMessages.type(m)) {
                    "ping" -> ch.socket.send(RelayMessages.PONG)
                    "data" -> {
                        val payload = RelayMessages.string(m, "payload") ?: continue
                        // a frame that does not open ends the channel (the contract's rule)
                        val plain = ch.cipher.open(B64Url.decode(payload)).decodeToString()
                        var message = Tunnel.decode(plain) ?: continue
                        if (message is TunnelMessage.Frag) {
                            val whole = frags.accept(message) ?: continue
                            message = Tunnel.decode(whole) ?: continue
                        }
                        handle(ch, message)
                    }
                }
            }
        } finally {
            keepalive.cancel()
        }
    }

    private suspend fun handle(ch: Link, m: TunnelMessage) {
        when (m) {
            is TunnelMessage.Res -> {
                ch.pending[m.id]?.complete(RemoteResponse(m.status, m.body))
                // the stream could not be opened: try again in a moment
                if (m.id == ch.eventsId) resubscribe(ch, 2_000)
            }
            is TunnelMessage.Evt -> if (m.id == ch.eventsId) (m.data as? JsonObject)?.let { _events.emit(it) }
            is TunnelMessage.End -> if (m.id == ch.eventsId && m.reason != "unsub") resubscribe(ch, 1_000)
            else -> Unit
        }
    }

    private fun resubscribe(ch: Link, after: Long) {
        scope.launch {
            delay(after)
            if (channel.value !== ch) return@launch
            val id = ids.fetchAndAdd(1)
            ch.eventsId = id
            runCatching { ch.send(Tunnel.encode(subscription(id))) }
        }
    }

    private fun subscription(id: Int) = TunnelMessage.Sub(id, "/api/event", Tunnel.query("types" to eventTypes))

    /** One open channel: the socket, its cipher, the requests waiting for an answer. */
    private class Link(val socket: RelaySocket, val cipher: FrameCipher) {
        val pending = ConcurrentMap<Int, CompletableDeferred<RemoteResponse>>()
        private val sending = Mutex()
        var eventsId = 0

        /** Encrypts and sends [text], as fragments when it is long; fragments go together. */
        suspend fun send(text: String) = sending.withLock {
            for (part in Fragments.split(text)) {
                val payload = cipher.seal(part.encodeToByteArray())
                socket.send(RelayMessages.data(payload))
            }
        }

        fun fail(e: Exception) {
            pending.values().forEach { it.completeExceptionally(e) }
        }
    }

    companion object {
        const val HELLO_TIMEOUT = 10_000L
        const val REQUEST_TIMEOUT = 65_000L
        const val PING_EVERY = 25_000L
        const val SILENCE_LIMIT = 70_000L
        const val OFFLINE_POLL = 5_000L

        /** 1 s, 2 s, 4 s … up to 30 s. */
        fun backoff(attempt: Int): Long = (1_000L shl (attempt - 1).coerceIn(0, 5)).coerceAtMost(30_000L)

        /** The events the app's screens use (CavCode docs/remote-api.md §5.8). */
        val SESSION_EVENT_TYPES = listOf(
            "session.created", "session.renamed", "session.archived", "session.unarchived", "session.deleted", "session.moved",
            "session.agent.selected", "session.model.selected", "session.usage.updated",
            "session.execution.started", "session.execution.succeeded", "session.execution.failed", "session.execution.interrupted",
            "session.inbox.enqueued", "session.inbox.delivered", "session.inbox.cancelled", "session.inbox.delivery.changed",
            "session.synthetic", "session.skill.activated", "session.shell.started", "session.shell.ended",
            "session.step.started", "session.step.ended", "session.step.failed",
            "session.text.started", "session.text.delta", "session.text.ended",
            "session.reasoning.started", "session.reasoning.delta", "session.reasoning.ended",
            "session.tool.input.started", "session.tool.input.delta", "session.tool.input.ended",
            "session.tool.called", "session.tool.progress", "session.tool.success", "session.tool.failed",
            "session.retry.scheduled", "session.compaction.started", "session.compaction.ended", "session.compaction.failed",
            "session.revert.committed",
            "permission.asked", "permission.replied", "form.created", "form.replied", "form.cancelled",
            "model.updated", "agent.updated", "project.updated",
        )
    }
}

/** A small copy-on-write map, safe across threads on every platform. */
@OptIn(ExperimentalAtomicApi::class)
internal class ConcurrentMap<K, V> {
    private val ref = AtomicReference<Map<K, V>>(emptyMap())
    private fun update(f: (Map<K, V>) -> Map<K, V>) {
        while (true) {
            val current = ref.load()
            if (ref.compareAndSet(current, f(current))) return
        }
    }
    operator fun get(k: K): V? = ref.load()[k]
    operator fun set(k: K, v: V) = update { it + (k to v) }
    fun remove(k: K) = update { it - k }
    fun values(): Collection<V> = ref.load().values
}
