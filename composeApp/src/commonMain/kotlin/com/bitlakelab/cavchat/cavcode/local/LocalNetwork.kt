package com.bitlakelab.cavchat.cavcode.local

import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.cavcode.remote.DirectTimings
import com.bitlakelab.cavchat.cavcode.remote.LocalChannel
import com.bitlakelab.cavchat.cavcode.remote.LocalClientInfo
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
import kotlinx.coroutines.withTimeoutOrNull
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

    override suspend fun open(deviceId: String): LocalSession? {
        if (!enabled.value || !signedIn.value || deviceId.isEmpty()) return null
        val target = computers.value.firstOrNull { it.deviceId == deviceId } ?: return null
        val addrs = PrivateAddresses.forDial(target.addrs).ifEmpty { return null }
        // the stored certificate is enough: the relay is out of reach, so the account API may be too
        if (!identity.ensure(request = false)) return null
        withTimeoutOrNull(timing.revocationsBeforeDial) { identity.refreshRevocations() }
        val stream = try {
            engine.dialLocal(target.endpointId, addrs, DIAL_TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        // who answered is its certificate, which the engine checked: a host of this account, the computer asked for
        val peer = stream.peer
        if (peer?.text("role") != "host" || peer.text("dev") != deviceId) {
            stream.close(CLOSE_CERTIFICATE)
            return null
        }
        return try {
            val channel = LocalChannel.open(stream.asDuplex(), "local:${stream.id}", info(), timings, now)
            sessions.withLock {
                open.removeAll { it.isClosed }
                open += channel
            }
            // the setting may have turned off meanwhile
            if (!enabled.value) closeSessions()
            LocalSession(channel)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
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

    private fun onControl(event: JsonObject) {
        when (event.text("type")) {
            "peer_found" -> {
                val endpoint = event.text("endpoint_id") ?: return
                val dev = event.text("dev") ?: return
                val addrs = (event["addrs"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                val computer = FoundComputer(endpoint, event.text("name")?.takeIf { it.isNotBlank() } ?: "Computer", dev, addrs)
                found.update { it + (endpoint to computer) }
            }
            "peer_lost" -> event.text("endpoint_id")?.let { endpoint -> found.update { it - endpoint } }
        }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    companion object {
        /** `dial_local`'s timeout (the engine's default). */
        const val DIAL_TIMEOUT = 5_000L

        /** The close code of a certificate the client does not accept (the engine's code 2). */
        const val CLOSE_CERTIFICATE = 2L
    }
}
