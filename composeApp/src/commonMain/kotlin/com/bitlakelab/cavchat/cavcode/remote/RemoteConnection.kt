package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.cavcode.RemoteHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.atomics.AtomicInt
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

/**
 * The computer cannot be reached right now (not connected, or the channel ended mid-request).
 * [retryable]: the request may simply be sent again (the path changed under it).
 */
class RemoteUnavailable(message: String, val retryable: Boolean = false) : Exception(message)

/**
 * One computer, kept connected while a screen needs it: the client socket through the relay,
 * the `cavcode-remote/1` channel in it, requests and their answers, and CavCode's event stream
 * (cavchat-cloud docs/CAVCODE.md §4, CavCode docs/remote-api.md §2–3 and §8).
 *
 * Reconnects with backoff after a network loss or a relay restart, follows the host when CavCode
 * registers again (a new host id for the same device), stops on sign-out. Each new channel
 * subscribes to the event stream again; its first event, `server.connected`, tells screens to
 * read the current state again.
 *
 * Inside the channel the traffic may move to a direct connection ([DirectConfig], DIRECT.md §3):
 * [path] says where it goes. While it is on a direct path, a lost relay socket does not stop the
 * session: it reconnects in the background and resumes the session on the new channel (§3.8).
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
    private val direct: DirectConfig = DirectConfig.off(),
    /** Local sessions with the computer when the relay is out of reach (DIRECT.md §5.5); null: none. */
    private val local: LocalDialer? = null,
) {
    private val _host = MutableStateFlow(initial)
    val host: StateFlow<RemoteHost> = _host.asStateFlow()

    private val _state = MutableStateFlow<RemoteState>(RemoteState.Connecting)
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val _path = MutableStateFlow<ConnectionPath>(ConnectionPath.Relay)

    /** Where the traffic goes while connected: through the relay, or on a direct path. */
    val path: StateFlow<ConnectionPath> = _path.asStateFlow()

    private val _events = MutableSharedFlow<JsonObject>(extraBufferCapacity = 512)

    /** The envelopes of `/api/event`, `server.connected` first on every new channel. */
    val events: SharedFlow<JsonObject> = _events.asSharedFlow()

    private val ids = AtomicInt(1)
    private val session = MutableStateFlow<TunnelSession?>(null)
    private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val paused = MutableStateFlow(false)
    private val socket = AtomicReference<RelaySocket?>(null)
    private val localChannel = AtomicReference<LocalChannel?>(null)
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
        socket.load()?.let { s -> scope.launch { s.close(1000, "background") } }
        localChannel.load()?.let { c -> scope.launch { c.close() } }
    }

    /** Back in the foreground: reconnects when paused, and asks for a direct path again (§3.7). */
    fun resume() {
        session.value?.trigger()
        if (!paused.value) return
        paused.value = false
        wake.trySend(Unit)
    }

    /** The device's network changed: a direct path may be possible now, or no longer (§3.7). */
    fun onNetworkChanged() {
        session.value?.trigger()
    }

    /** Ends the connection for good; [reason] is the state it is left in ([RemoteState.SignedOut] after a sign-out). */
    fun close(reason: RemoteState = RemoteState.Closed) {
        loop?.cancel()
        loop = null
        endSession()
        socket.load()?.let { s -> scope.launch { s.close(1000, "closed") } }
        localChannel.load()?.let { c -> scope.launch { c.close() } }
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
        val s = withTimeoutOrNull(connectWait) { session.filterNotNull().first() }
            ?: throw RemoteUnavailable(unavailableMessage())
        val id = ids.fetchAndAdd(1)
        return s.request(id, TunnelMessage.Req(id, method, path, query, body), REQUEST_TIMEOUT)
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
                endSession()
                _state.value = RemoteState.Paused
                paused.first { !it }
                attempt = 0
            }
            // a session still alive here lives on a direct path without the relay (§3.8)
            val detached = session.value
            if (attempt == 0 && detached == null) _state.value = RemoteState.Connecting
            when (val end = connectOnce(detached)) {
                End.SignedOut -> {
                    endSession()
                    _state.value = RemoteState.SignedOut
                    return
                }
                End.HostGone -> {
                    if (session.value == null) _state.value = RemoteState.HostOffline
                    if (!awaitHostBack()) return
                    attempt = 0
                }
                End.Paused -> Unit
                is End.Lost -> {
                    attempt = if (end.wasOpen) 1 else attempt + 1
                    val wait = backoff(attempt)
                    if (session.value == null) _state.value = RemoteState.Reconnecting(attempt, now() + wait, end.reason)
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
                    endSession()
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

    private suspend fun connectOnce(detached: TunnelSession?): End {
        val host = _host.value
        // a computer found only on this network: a local session, or the account's list once online
        if (host.publicKey.isEmpty() && host.deviceId.isNotEmpty()) {
            connectLocal(host, listed = false)?.let { return it }
            // still found here: a dial that failed is tried again, the account's list is not asked
            if (local?.isNearby(host.deviceId) == true) return End.Lost("Couldn't reach your computer on this network.", wasOpen = false)
            return refreshHost("Your computer is not on this network.")
        }
        val hostKey = try {
            B64Url.decode(host.publicKey).also { require(it.size == 65) }
        } catch (e: Exception) {
            return refreshHost("This computer's key is not valid.")
        }
        val relay = try {
            transport.connect(host.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RelayRefused) {
            // the relay out of reach (no status: a network error or a timeout), not a refusal (§5.5)
            if (e.status == null && detached == null) connectLocal(host, listed = true)?.let { return it }
            return when (e.status) {
                404 -> End.HostGone
                409 -> End.Lost("Too many devices are connected to this computer.", wasOpen = false)
                429 -> End.Lost("Too many attempts; waiting a moment.", wasOpen = false)
                // 401 and a refusal without a status: the account list says what changed
                else -> refreshHost(if (e.status == null) "No connection." else "The connection was refused (${e.status}).")
            }
        } catch (e: Exception) {
            if (detached == null) connectLocal(host, listed = true)?.let { return it }
            return End.Lost("No connection.", wasOpen = false)
        }
        socket.store(relay)
        var opened = false
        try {
            val channel = RelayChannel.open(relay, RemoteCrypto.generateKeyPair(), hostKey, HELLO_TIMEOUT)
            opened = true
            val current = attach(channel, detached)
            _state.value = RemoteState.Connected(channel.id)
            if (paused.value) relay.close(1000, "background")
            channel.pump(scope, now, PING_EVERY, SILENCE_LIMIT) { m, size -> current.fromRelay(channel, m, size) }
        } catch (e: CancellationException) {
            // closed for good, or the scope ended: the WebSocket outlives this coroutine, and once
            // the reference below is cleared nothing else would close it (the relay and the host
            // would keep the channel until the relay's silence limit)
            withContext(NonCancellable) { withTimeoutOrNull(CLOSE_WAIT) { relay.close(1000, "closed") } }
            throw e
        } catch (_: Exception) {
            relay.close(1000, "")
        } finally {
            socket.compareAndSet(relay, null)
        }
        if (paused.value) {
            endSession()
            return End.Paused
        }
        val code = relay.closeCode()
        // 4401 signs out and 4410 is the host's choice: both end a direct path too; any other
        // ending keeps a session that is on a direct path (§3.8)
        val keep = code != RelayMessages.SESSION_ENDED && code != RelayMessages.CHANNEL_CLOSED &&
            session.value?.relayLost() == true
        if (!keep) endSession()
        return when (code) {
            RelayMessages.SESSION_ENDED -> {
                lookup(host) // lets the account notice the ended session and sign out
                End.SignedOut
            }
            RelayMessages.HOST_LEFT -> End.HostGone
            RelayMessages.CHANNEL_CLOSED -> End.Lost("CavCode closed the connection.", opened)
            RelayMessages.RESTARTING -> End.Lost("The relay is restarting.", opened)
            RelayMessages.TIMEOUT -> End.Lost("The connection timed out.", opened)
            else -> if (opened) End.Lost("The connection was lost.", true) else refreshHost("No connection.")
        }
    }

    /**
     * The session for a newly opened [channel]: the [detached] one when the host resumes it
     * (`path.resume` first, §3.8), else a new one that subscribes and asks for a direct path.
     */
    private suspend fun attach(channel: RelayChannel, detached: TunnelSession?): TunnelSession {
        if (detached != null && session.value === detached) {
            val resume = detached.resumeRequest(channel.id)
            if (resume != null) {
                channel.send(Tunnel.encode(resume))
                val answer = channel.firstMessage(direct.timings.resumeWait)
                if (answer is PathMessage.Resumed && answer.ok) {
                    detached.relayBack(channel)
                    return detached
                }
            }
            // not resumed: the old direct connection closes and this channel starts afresh
            endSession(RemoteUnavailable(TunnelSession.CHANGED, retryable = true))
        }
        val created = TunnelSession(
            parent = scope,
            relay = channel,
            direct = direct,
            ids = ids,
            eventTypes = eventTypes,
            onEvent = { _events.emit(it) },
            onPath = { _path.value = it },
            onEnded = ::onSessionEnded,
        )
        session.value = created
        created.start(fresh = true)
        return created
    }

    /** A session that lived on a direct path without the relay lost that path too. */
    private fun onSessionEnded(ended: TunnelSession, reason: String) {
        if (!session.compareAndSet(ended, null)) return
        ended.close(RemoteUnavailable(reason, retryable = true))
        _path.value = ConnectionPath.Relay
        if (_state.value is RemoteState.Connected) _state.value = RemoteState.Reconnecting(1, now(), reason)
        wake.trySend(Unit)
    }

    private fun endSession(error: Exception = RemoteUnavailable(TunnelSession.LOST, retryable = true)) {
        val s = session.value ?: return
        if (!session.compareAndSet(s, null)) return
        s.close(error)
        _path.value = ConnectionPath.Relay
    }

    /**
     * A local session with [host] on this network (DIRECT.md §5.4, §5.5 step 2) and a new tunnel
     * session on it, until it ends; null when none could be opened. The host offers no direct
     * paths there: the session is already direct. [listed]: the account lists [host].
     */
    private suspend fun connectLocal(host: RemoteHost, listed: Boolean): End? {
        val opened = when (val dial = local?.open(host.deviceId, listed) ?: return null) {
            is LocalDial.Opened -> dial.session
            LocalDial.Failed -> return null
            LocalDial.Unchecked -> return End.Lost("Couldn't check this computer with your account.", wasOpen = false)
        }
        val channel = opened.channel
        localChannel.store(channel)
        try {
            endSession()
            val created = TunnelSession(
                parent = scope,
                relay = channel,
                direct = DirectConfig.off(),
                ids = ids,
                eventTypes = eventTypes,
                onEvent = { _events.emit(it) },
                onPath = {},
                onEnded = ::onSessionEnded,
            )
            session.value = created
            created.start(fresh = true)
            _path.value = ConnectionPath.Local
            _state.value = RemoteState.Connected(channel.id)
            if (paused.value) channel.close()
            channel.pump(scope) { m, size -> created.fromRelay(channel, m, size) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { channel.close() }
            throw e
        } catch (_: Exception) {
            channel.close()
        } finally {
            localChannel.compareAndSet(channel, null)
        }
        endSession()
        if (paused.value) return End.Paused
        return End.Lost("The connection on this network ended.", wasOpen = true)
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

    companion object {
        const val HELLO_TIMEOUT = 10_000L
        const val REQUEST_TIMEOUT = 65_000L
        const val PING_EVERY = 25_000L
        const val SILENCE_LIMIT = 70_000L

        /** How long closing the relay socket may take when the connection ends. */
        const val CLOSE_WAIT = 2_000L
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
    fun keys(): Set<K> = ref.load().keys

    /** Removes [k] and returns what it held, atomically. */
    fun take(k: K): V? {
        while (true) {
            val current = ref.load()
            val v = current[k] ?: return null
            if (ref.compareAndSet(current, current - k)) return v
        }
    }
}
