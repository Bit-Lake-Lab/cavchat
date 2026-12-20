package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.cavcode.api.CavCodeApi
import com.bitlakelab.cavchat.cavcode.api.RemoteCaller
import com.bitlakelab.cavchat.cavcode.local.FoundComputer
import com.bitlakelab.cavchat.cavcode.local.LocalNetwork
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
 *
 * With [local] sessions, the list also has the account's computers found on this network (merged
 * by device id), and a connection that cannot reach the relay opens a local session with its
 * computer when it is here (DIRECT.md §5.5).
 */
class CavCodeRemote(
    private val account: AccountManager,
    private val hosts: suspend () -> List<RemoteHost>?,
    private val transport: RelayTransport,
    private val scope: CoroutineScope,
    private val pauseInBackground: Boolean,
    private val direct: DirectConfig = DirectConfig.off(),
    networkChanges: Flow<Unit> = emptyFlow(),
    private val local: LocalNetwork? = null,
) {
    /** The account's list as last read. */
    private val listed = MutableStateFlow(HostsState())
    private val _state = MutableStateFlow(HostsState())

    /** The account's list, with the computers found on this network merged in. */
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
                    updateListed { HostsState() }
                    closeAll(RemoteState.SignedOut)
                }
            }
        }
        if (local != null) scope.launch { local.computers.collect { publish() } }
        scope.launch {
            networkChanges.collect { synchronizedOpen { open.values.toList() }.forEach { it.handle.connection.onNetworkChanged() } }
        }
    }

    /** Reads the list again. */
    suspend fun refresh() {
        updateListed { it.copy(loading = true, error = null) }
        try {
            val list = hosts()
            updateListed {
                if (list == null) HostsState() else HostsState(hosts = list, loaded = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateListed { it.copy(loading = false, loaded = true, error = "Couldn't load your computers. Check your connection and try again.") }
        }
    }

    /** A screen shows the list: computers on this network are looked for meanwhile, until [unwatchNearby]. */
    fun watchNearby() {
        local?.acquire()
    }

    fun unwatchNearby() {
        local?.release()
    }

    /** The host [hostId] as last listed, reading the list when it is not there. */
    suspend fun find(hostId: String): RemoteHost? {
        synchronizedOpen { open[hostId] }?.let { return it.handle.connection.host.value }
        // a sign-in still finishing (the app opened on a computer or a session): its result first
        withTimeoutOrNull(FINISHING_WAIT) { account.state.first { it !is AccountState.Finishing } }
        state.value.hosts.firstOrNull { it.matches(hostId) }?.let { return it }
        refresh()
        return state.value.hosts.firstOrNull { it.matches(hostId) }
    }

    /** [hostId] is this host's id, or the id it had when it was found only on this network. */
    private fun RemoteHost.matches(hostId: String) =
        id == hostId || (hostId.startsWith(LOCAL_ID_PREFIX) && deviceId.isNotEmpty() && deviceId == hostId.removePrefix(LOCAL_ID_PREFIX))

    /** A connection to [host] for one screen; give it back with [release]. */
    fun acquire(host: RemoteHost): RemoteHostHandle = synchronizedOpen {
        val existing = open[host.id] ?: open.values.firstOrNull { it.handle.connection.host.value.id == host.id }
        if (existing != null) {
            existing.users++
            existing.closing?.cancel()
            existing.closing = null
            return@synchronizedOpen existing.handle
        }
        val connection = RemoteConnection(host, transport, ::lookup, scope, direct = direct, local = local)
        val entry = Entry(RemoteHostHandle(connection), users = 1)
        // an open connection may need a local session: computers on this network are looked for meanwhile
        local?.acquire()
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
                        local?.release()
                    }
                }
            }
        }
    }

    /** The app went to the background / came back. */
    fun onBackground() {
        local?.onBackground()
        synchronizedOpen {
            background = true
            if (pauseInBackground) open.values.forEach { it.handle.connection.pause() }
        }
    }

    fun onForeground() {
        local?.onForeground()
        synchronizedOpen {
            background = false
            open.values.forEach { it.handle.connection.resume() }
        }
    }

    private fun closeAll(reason: RemoteState = RemoteState.Closed) = synchronizedOpen {
        open.values.forEach { it.closing?.cancel(); it.handle.connection.close(reason); local?.release() }
        open.clear()
    }

    private fun updateListed(change: (HostsState) -> HostsState) {
        listed.update(change)
        publish()
    }

    private fun publish() {
        val l = listed.value
        val found = local?.computers?.value.orEmpty()
        _state.value = l.copy(hosts = mergeNearby(l.hosts, found))
    }

    /** Where [host] is now: listed under its id, or under a new id for the same device. */
    private suspend fun lookup(host: RemoteHost): HostLookup = try {
        val list = hosts() ?: return HostLookup.SignedOut
        updateListed { it.copy(hosts = list, loaded = true, error = null) }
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

/**
 * The account's computers as the relay lists them plus those found on this network, merged by
 * device id (DIRECT.md §5.5 step 3): a listed one found here is [RemoteHost.nearby]; one found
 * only here is listed under [LOCAL_ID_PREFIX] and its device id.
 */
internal fun mergeNearby(listed: List<RemoteHost>, found: List<FoundComputer>): List<RemoteHost> {
    if (found.isEmpty()) return listed
    val here = found.associateBy { it.deviceId }
    val merged = listed.map { h -> if (h.deviceId.isNotEmpty() && h.deviceId in here) h.copy(nearby = true) else h }
    val listedDevices = listed.mapNotNull { h -> h.deviceId.takeIf { it.isNotEmpty() } }.toSet()
    val onlyHere = found
        .filter { it.deviceId !in listedDevices }
        .map { RemoteHost(id = LOCAL_ID_PREFIX + it.deviceId, name = it.name, deviceId = it.deviceId, nearby = true) }
    return merged + onlyHere
}
