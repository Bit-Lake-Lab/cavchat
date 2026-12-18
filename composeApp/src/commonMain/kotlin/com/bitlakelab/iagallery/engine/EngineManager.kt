package com.bitlakelab.iagallery.engine

import com.bitlakelab.cavs.mesh.CavsMesh
import com.bitlakelab.cavs.mesh.MeshConfig
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.settings.EngineMode
import com.bitlakelab.iagallery.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Owns the [MeshClient] the app talks to: the CAVS Mesh runtime opened on the configured
 * source, or the demo engine when the user picks it or the runtime cannot be opened.
 * Reopens when the source or the engine mode changes.
 *
 * The runtime holds its data directory (a lock on its CAVS DB repository) until it is closed,
 * so one is open at a time: opens run one after another, each closing the runtime open before
 * it (which waits for the calls in flight), and an open that finds the directory still held —
 * by a runtime of a process that is going away — waits for it rather than falling back to the
 * demo engine.
 */
class EngineManager(
    private val settings: SettingsRepository,
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val openRuntime: (MeshConfig) -> MeshClient = { SdkMeshClient(CavsMesh.open(it)) },
    /** How long an open waits, in all, for a data directory another runtime holds. */
    private val lockWait: Duration = 10.seconds,
    private val lockRetry: Duration = 250.milliseconds,
) {
    data class State(
        val kind: String,
        val runtimeVersion: String,
        val source: String,
        /** Why the demo engine is in use when the user asked for the runtime. */
        val fallbackReason: String? = null,
        /** Bumped on every reopen, so screens can drop what they cached. */
        val generation: Int = 0,
    ) {
        val isDemo: Boolean get() = kind == "demo"
    }

    @Volatile
    private var current: MeshClient = DemoMeshClient(null)
    private val _state = MutableStateFlow(State("demo", "demo", settings.sourceUrl))
    val state: StateFlow<State> = _state.asStateFlow()

    val client: MeshClient get() = current

    val meshDir: String = Files.join(platform.dataDir, "mesh")

    private var openedKey: Triple<EngineMode, String, String>? = null
    private val opening = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)

    init {
        // The first open here, so the screens get the runtime at once; the later ones on the
        // scope, one at a time.
        val held = !open(final = false)
        scope.launch {
            if (held) reopenNow()
            val changed = settings.settings
                .map { Triple(it.engineMode, settings.sourceUrl, it.sourceToken) }
                .distinctUntilChanged()
                .filter { it != openedKey }
                .map { }
            merge(changed, requests.receiveAsFlow()).collect { reopenNow() }
        }
    }

    /** Opens the engine again (after the runtime failed, or to pick up a new source). */
    fun reopen() {
        requests.trySend(Unit)
    }

    /** Opens what the settings name, waiting up to [lockWait] for a data directory still held. */
    private suspend fun reopenNow() = opening.withLock {
        var tries = (lockWait / lockRetry).toInt()
        while (!open(final = tries-- <= 0)) delay(lockRetry)
    }

    /**
     * Closes the engine that is open, then opens the one the settings name. False when the
     * runtime's data directory is held by another runtime and [final] is false: then nothing
     * else changed, and the caller tries again.
     */
    private fun open(final: Boolean): Boolean {
        val mode = settings.settings.value.engineMode
        val source = settings.sourceUrl
        val token = settings.settings.value.sourceToken
        // Before the next one opens: the runtime lets go of its data directory when closed,
        // after the calls in flight have returned.
        runCatching { current.close() }
        var reason: String? = null
        val next: MeshClient = if (mode == EngineMode.Demo) {
            demo()
        } else {
            try {
                Files.mkdirs(meshDir)
                openRuntime(MeshConfig(dataDir = meshDir, source = source, token = token.ifBlank { null }))
            } catch (t: Throwable) {
                if (!final && isHeld(t)) return false
                reason = t.message ?: t::class.simpleName ?: "the runtime could not be opened"
                demo()
            }
        }
        current = next
        openedKey = Triple(mode, source, token)
        _state.value = State(next.kind, next.runtimeVersion, source, reason, _state.value.generation + 1)
        return true
    }

    private fun demo() = DemoMeshClient(Files.join(platform.dataDir, "demo-installed.json"))

    companion object {
        /** The runtime's data directory is open in another runtime (CAVS DB's repository lock). */
        fun isHeld(t: Throwable): Boolean = t.message?.contains("in use by another process") == true
    }
}
