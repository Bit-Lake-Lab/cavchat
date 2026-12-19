package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.RemoteCaller
import com.bitlakelab.cavchat.cavcode.remote.DirectConfig
import com.bitlakelab.cavchat.cavcode.remote.HostLookup
import com.bitlakelab.cavchat.cavcode.remote.RelayTransport
import com.bitlakelab.cavchat.cavcode.remote.RemoteConnection
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** The account's computers with CavCode's remote on. */
data class HostsState(
    val hosts: List<RemoteHost> = emptyList(),
    val loading: Boolean = false,
    /** Read at least once since sign-in. */
    val loaded: Boolean = false,
    val error: String? = null,
)

/** A computer the app is connected to, and CavCode's API on it. */
class RemoteHostHandle(val connection: RemoteConnection) {
    val api = CavCodeApi(RemoteCaller { method, path, query, body -> connection.request(method, path, query, body) })
}

/**
 * CavCode remote sessions: the list of the account's computers, and one connection per
 * computer that screens share while any of them shows it (closed a little after the last one
 * leaves, so going from a computer to one of its sessions keeps the channel). On Android and
 * iOS the channels close while the app is in the background and reconnect on return.
 *
 * With [direct] connections allowed, each connection moves its traffic to a direct path when it
 * can; [networkChanges] and the return to the foreground make it try again.
 */
class CavCodeRemote(
    private val account: AccountManager,
    private val hosts: suspend () -> List<RemoteHost>?,
    private val transport: RelayTransport,
    private val scope: CoroutineScope,
    private val pauseInBackground: Boolean,
    private val direct: DirectConfig = DirectConfig.off(),
    networkChanges: Flow<Unit> = emptyFlow(),
) {
    private val _state = MutableStateFlow(HostsState())
    val state: StateFlow<HostsState> = _state.asStateFlow()

    private class Entry(val handle: RemoteHostHandle, var users: Int, var closing: Job? = null)

    private val open = HashMap<String, Entry>()
    private var background = false

    // a tiny lock around [open]: screens call in from the main thread, closing runs on the app scope
    // (set before init, whose sign-out handler may close sessions at once on another thread)
    @OptIn(ExperimentalAtomicApi::class)
    private val busy = AtomicInt(0)

    init {
        scope.launch {
            account.state.collect { s ->
                if (s is AccountState.SignedOut) {
                    _state.value = HostsState()
                    closeAll(RemoteState.SignedOut)
                }
            }
        }
        scope.launch {
            networkChanges.collect { synchronizedOpen { open.values.toList() }.forEach { it.handle.connection.onNetworkChanged() } }
        }
    }

    /** Reads the list again. */
    suspend fun refresh() {
        _state.update { it.copy(loading = true, error = null) }
        try {
            val list = hosts()
            _state.update {
                if (list == null) HostsState() else HostsState(hosts = list, loaded = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, loaded = true, error = "Couldn't load your computers. Check your connection and try again.") }
        }
    }

    /** The host [hostId] as last listed, reading the list when it is not there. */
    suspend fun find(hostId: String): RemoteHost? {
        synchronizedOpen { open[hostId] }?.let { return it.handle.connection.host.value }
        // a sign-in still finishing (the app opened on a computer or a session): its result first
        withTimeoutOrNull(FINISHING_WAIT) { account.state.first { it !is AccountState.Finishing } }
        state.value.hosts.firstOrNull { it.id == hostId }?.let { return it }
        refresh()
        return state.value.hosts.firstOrNull { it.id == hostId }
    }

    /** A connection to [host] for one screen; give it back with [release]. */
    fun acquire(host: RemoteHost): RemoteHostHandle = synchronizedOpen {
        val existing = open[host.id] ?: open.values.firstOrNull { it.handle.connection.host.value.id == host.id }
        if (existing != null) {
            existing.users++
            existing.closing?.cancel()
            existing.closing = null
            return@synchronizedOpen existing.handle
        }
        val connection = RemoteConnection(host, transport, ::lookup, scope, direct = direct)
        val entry = Entry(RemoteHostHandle(connection), users = 1)
        open[host.id] = entry
        if (background && pauseInBackground) connection.pause()
        connection.start()
        entry.handle
    }

    fun release(handle: RemoteHostHandle) {
        synchronizedOpen {
            val (key, entry) = open.entries.firstOrNull { it.value.handle === handle }?.toPair() ?: return@synchronizedOpen
            entry.users--
            if (entry.users > 0) return@synchronizedOpen
            entry.closing = scope.launch {
                delay(CLOSE_AFTER)
                synchronizedOpen {
                    if (entry.users == 0) {
                        open.remove(key)
                        entry.handle.connection.close()
                    }
                }
            }
        }
    }

    /** The app went to the background / came back. */
    fun onBackground() {
        synchronizedOpen {
            background = true
            if (pauseInBackground) open.values.forEach { it.handle.connection.pause() }
        }
    }

    fun onForeground() {
        synchronizedOpen {
            background = false
            open.values.forEach { it.handle.connection.resume() }
        }
    }

    private fun closeAll(reason: RemoteState = RemoteState.Closed) = synchronizedOpen {
        open.values.forEach { it.closing?.cancel(); it.handle.connection.close(reason) }
        open.clear()
    }

    /** Where [host] is now: listed under its id, or under a new id for the same device. */
    private suspend fun lookup(host: RemoteHost): HostLookup = try {
        val list = hosts() ?: return HostLookup.SignedOut
        _state.update { it.copy(hosts = list, loaded = true, error = null) }
        val found = list.firstOrNull { it.id == host.id }
            ?: list.firstOrNull { host.deviceId.isNotEmpty() && it.deviceId == host.deviceId }
        if (found != null) HostLookup.Found(found) else HostLookup.Gone
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        HostLookup.Failed(e.message ?: "error")
    }

    @OptIn(ExperimentalAtomicApi::class)
    private inline fun <T> synchronizedOpen(block: () -> T): T {
        while (!busy.compareAndSet(0, 1)) Unit
        try {
            return block()
        } finally {
            busy.store(0)
        }
    }

    companion object {
        const val CLOSE_AFTER = 20_000L
        const val FINISHING_WAIT = 30_000L
    }
}
