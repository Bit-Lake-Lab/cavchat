package com.bitlakelab.cavchat.cavcode.local

import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.cavcode.remote.DirectTimings
import com.bitlakelab.cavchat.cavcode.remote.LocalChannel
import com.bitlakelab.cavchat.cavcode.remote.LocalClientInfo
import com.bitlakelab.cavchat.cavcode.remote.LocalDial
import com.bitlakelab.cavchat.cavcode.remote.LocalDialer
import com.bitlakelab.cavchat.cavcode.remote.LocalSession
import com.bitlakelab.cavchat.cavcode.remote.asDuplex
import com.bitlakelab.cavchat.cavcode.remote.monotonicMillis
import com.bitlakelab.cavchat.p2p.P2pEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A computer of this account that CavCode advertises on this network (DIRECT.md §5.3, the engine's `peer_found`). */
data class FoundComputer(
    /** Its current local endpoint (it changes every hour). */
    val endpointId: String,
    val name: String,
    val deviceId: String,
    /** `ip:port`, private only. */
    val addrs: List<String>,
)

/**
 * A local session that went ahead without a fresh revocation list (offline, or a listed computer
 * while the account answered with an error): which computer, when (Unix milliseconds), and the
 * list it used. Kept for diagnostics.
 */
data class StaleDial(val deviceId: String, val at: Long, val listFetchedAt: Long?, val why: RevocationFetch, val listed: Boolean)

/** How the app browses `_cavcode._udp` (§5.3): in the engine, or with the system's browser feeding the engine (iOS). */
interface LocalBrowser {
    suspend fun start(engine: P2pEngine)
    suspend fun stop(engine: P2pEngine)
}

/** The platform's permission to receive multicast while browsing (Android's `WifiManager.MulticastLock`). */
interface MulticastGuard {
    fun acquire()
    fun release()
}

/** The engine browses (desktop, Android): `browse_start` and `browse_stop`, under [multicast]. */
class EngineBrowser(private val multicast: MulticastGuard? = null) : LocalBrowser {
    override suspend fun start(engine: P2pEngine) {
        multicast?.acquire()
        try {
            engine.call("browse_start")
        } catch (e: Throwable) {
            multicast?.release()
            throw e
        }
    }

    override suspend fun stop(engine: P2pEngine) {
        try {
            if (engine.isRunning) engine.call("browse_stop")
        } finally {
            multicast?.release()
        }
    }
}

/**
 * Local sessions with CavCode (DIRECT.md §5), while they are wanted: signed in, "Find my computers
 * on this network" [enabled], the app in the foreground, and a CavCode screen or connection using
 * them ([acquire]). Meanwhile this keeps the device's certificate and the revocation list in the
 * engine ([LocalIdentity]), browses for the account's computers on this network ([computers]) and
 * opens local sessions with them ([open]). Signing out forgets the certificate.
 */
class LocalNetwork(
    private val engine: P2pEngine,
    private val identity: LocalIdentity,
    private val browser: LocalBrowser,
    private val enabled: StateFlow<Boolean>,
    accountStates: Flow<AccountState>,
    /** What this app says about itself in `path.info`. */
    private val info: () -> LocalClientInfo,
    private val scope: CoroutineScope,
    private val timing: LocalTiming = LocalTiming(),
    private val timings: DirectTimings = DirectTimings(),
    private val now: () -> Long = monotonicMillis(),
) : LocalDialer {
    private val users = MutableStateFlow(0)
    private val foreground = MutableStateFlow(true)
    private val signedIn = MutableStateFlow(false)
    private val found = MutableStateFlow<Map<String, FoundComputer>>(emptyMap())
    private val browsing = Mutex()
    private var browsingNow = false

    /** The local sessions this opened, closed when the setting turns off. */
    private val sessions = Mutex()
    private val open = mutableListOf<LocalChannel>()

    private val _staleDials = MutableStateFlow<List<StaleDial>>(emptyList())

    /** The last [MAX_STALE_DIALS] local sessions opened with a revocation list that was not fresh. */
    val staleDials: StateFlow<List<StaleDial>> = _staleDials

    /** The account's computers found on this network, one per device. */
    val computers: StateFlow<List<FoundComputer>> = found
        .map { byEndpoint -> byEndpoint.values.associateBy { it.deviceId }.values.toList() }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch { engine.control.collect(::onControl) }
        scope.launch {
            var wasSignedIn = false
            accountStates.collect { state ->
                when (state) {
                    is AccountState.SignedIn -> {
                        wasSignedIn = true
                        signedIn.value = true
                    }
                    is AccountState.SignedOut -> {
                        signedIn.value = false
                        // only a signed-in → signed-out change: the app starts signed out until the account loads
                        if (wasSignedIn) {
                            wasSignedIn = false
                            stopBrowsing()
                            identity.clear()
                        }
                    }
                    AccountState.Finishing -> Unit
                }
            }
        }
        // the setting covers local sessions too: turning it off ends those open
        scope.launch { enabled.collect { on -> if (!on) closeSessions() } }
        scope.launch {
            combine(signedIn, enabled, users, foreground) { s, e, u, f -> s && e && u > 0 && f }
                .distinctUntilChanged()
                .collectLatest { active -> if (active) run() else stopBrowsing() }
        }
    }

    /** A screen or connection uses local sessions until [release]. */
    fun acquire() = users.update { it + 1 }

    fun release() = users.update { (it - 1).coerceAtLeast(0) }

    fun onForeground() {
        foreground.value = true
    }

    fun onBackground() {
        foreground.value = false
    }

    override fun isNearby(deviceId: String): Boolean =
        enabled.value && signedIn.value && computers.value.any { it.deviceId == deviceId }

    /**
     * A local session with the computer of [deviceId] found here. Before the dial the revocation
     * list is fetched (§5.2): for a [listed] computer (the relay is out of reach, so the account
     * API may be too) briefly, then the last list does; a computer the account does not list needs
     * a fresh one whenever the account API answers, and gets [LocalDial.Unchecked] when it answers
     * without one. A dial with a list that is not fresh is recorded in [staleDials].
     */
    override suspend fun open(deviceId: String, listed: Boolean): LocalDial {
        if (!enabled.value || !signedIn.value || deviceId.isEmpty()) return LocalDial.Failed
        val target = computers.value.firstOrNull { it.deviceId == deviceId } ?: return LocalDial.Failed
        val addrs = PrivateAddresses.forDial(target.addrs).ifEmpty { return LocalDial.Failed }
        // the stored certificate is enough: the relay is out of reach, so the account API may be too
        if (!identity.ensure(request = false)) return LocalDial.Failed
        val mine = identity.identity.value ?: return LocalDial.Failed
        val check = identity.checkRevocations(if (listed) timing.revocationsBeforeDial else timing.revocationsBeforeUnlistedDial)
        if (check is RevocationCheck.Stale && check.why == RevocationFetch.Refused && !listed) return LocalDial.Unchecked
        val stream = try {
            engine.dialLocal(target.endpointId, addrs, DIAL_TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return LocalDial.Failed
        }
        // who answered is its certificate, which the engine checked: a host of this account (checked
        // again here), the computer asked for
        val peer = stream.peer
        if (peer?.text("role") != "host" || peer.text("dev") != deviceId || peer.text("acct") != mine.acct) {
            stream.close(CLOSE_CERTIFICATE)
            return LocalDial.Failed
        }
        if (check is RevocationCheck.Stale) {
            val dial = StaleDial(deviceId, identity.now(), check.fetchedAt, check.why, listed)
            _staleDials.update { (it + dial).takeLast(MAX_STALE_DIALS) }
        }
        return try {
            val channel = LocalChannel.open(stream.asDuplex(), "local:${stream.id}", info(), timings, now)
            sessions.withLock {
                open.removeAll { it.isClosed }
                open += channel
            }
            // the setting may have turned off meanwhile
            if (!enabled.value) closeSessions()
            LocalDial.Opened(LocalSession(channel))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LocalDial.Failed
        }
    }

    /** While active: the certificate, then browsing; renewal and revocations on their timers. */
    private suspend fun run(): Unit = coroutineScope {
        launch {
            while (true) {
                val held = identity.ensure()
                delay(if (held) timing.renewalCheck else timing.renewRetry)
            }
        }
        launch {
            while (true) {
                identity.refreshRevocations()
                delay(timing.revocations)
            }
        }
        // browsing needs the discovery key, which comes with the certificate
        identity.identity.first { it != null }
        var engineRun = engine.starts.value
        startBrowsing()
        // an engine that started again (with other relays, or after its process stopped) holds no
        // certificate and does not browse: both are set up again on it
        launch {
            engine.starts.collect { n ->
                if (n == engineRun) return@collect
                engineRun = n
                identity.ensure(request = false)
                stopBrowsing()
                startBrowsing()
            }
        }
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { stopBrowsing() }
        }
    }

    private suspend fun closeSessions() {
        val closing = sessions.withLock { open.toList().also { open.clear() } }
        closing.forEach { runCatching { it.close() } }
    }

    private suspend fun startBrowsing() = browsing.withLock {
        if (browsingNow) return@withLock
        browsingNow = runCatching { browser.start(engine) }.isSuccess
    }

    private suspend fun stopBrowsing() = browsing.withLock {
        if (browsingNow) runCatching { browser.stop(engine) }
        browsingNow = false
        found.value = emptyMap()
    }

    /**
     * `peer_found` and `peer_lost`. What a record carries is checked before it is used in ids and
     * routes (`local-<dev>`), even though only this account's records open.
     */
    private fun onControl(event: JsonObject) {
        when (event.text("type")) {
            "peer_found" -> {
                val endpoint = event.text("endpoint_id")?.takeIf(ENDPOINT_ID::matches) ?: return
                val dev = event.text("dev")?.takeIf(DEVICE_ID::matches) ?: return
                val addrs = (event["addrs"] as? JsonArray).orEmpty().take(MAX_ADDRS).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                val computer = FoundComputer(endpoint, displayName(event.text("name")), dev, addrs)
                found.update { if (endpoint in it || it.size < MAX_FOUND) it + (endpoint to computer) else it }
            }
            "peer_lost" -> event.text("endpoint_id")?.let { endpoint -> found.update { it - endpoint } }
        }
    }

    /** A computer's name as shown: without control characters, at most [MAX_NAME] characters. */
    private fun displayName(name: String?): String =
        name?.filterNot { it.isISOControl() }?.trim()?.take(MAX_NAME)?.takeIf { it.isNotBlank() } ?: "Computer"

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    companion object {
        /** `dial_local`'s timeout (the engine's default). */
        const val DIAL_TIMEOUT = 5_000L

        /** The close code of a certificate the client does not accept (the engine's code 2). */
        const val CLOSE_CERTIFICATE = 2L

        const val MAX_STALE_DIALS = 16

        /** The computers kept from `peer_found` (the engine reads at most 32 records, §5.3). */
        const val MAX_FOUND = 32
        const val MAX_ADDRS = 16
        const val MAX_NAME = 64

        /** A local endpoint id, as iroh prints it. */
        val ENDPOINT_ID = Regex("^[0-9a-f]{64}$")

        /** A device id as the account API makes them (`dev_…`); it ends up in ids and routes. */
        val DEVICE_ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
