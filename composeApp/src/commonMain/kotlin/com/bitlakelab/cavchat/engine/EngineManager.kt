package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavs.mesh.CavsMesh
import com.bitlakelab.cavs.mesh.MeshConfig
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.settings.SettingsRepository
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

/** Opens the platform's runtime: the SDK's on phones, the shared `cavs-mesh serve` on desktop. */
fun interface RuntimeOpener {
    fun open(config: MeshConfig): MeshClient

    companion object {
        /** The runtime embedded in the app, on [MeshConfig.dataDir]. */
        val Embedded = embedded { emptyMap() }

        /**
         * The embedded runtime, told the catalog's references ([SdkMeshClient.refs]) and the
         * backend's model catalog ([MeshConfig.catalog]).
         */
        fun embedded(refs: () -> Map<String, String>) = RuntimeOpener {
            Files.mkdirs(it.dataDir)
            SdkMeshClient(CavsMesh.open(it), hasCatalog = it.catalog != null, refs = refs)
        }
    }
}

/**
 * Owns the [MeshClient] the app talks to: the runtime [openRuntime] opens on the configured
 * source. When it cannot be opened, every model call fails saying why ([State.failure]).
 * Reopens when the source changes.
 *
 * The embedded runtime holds its data directory (a lock on its CAVS DB repository) until it is
 * closed, so one is open at a time: opens run one after another, each closing the runtime open
 * before it (which waits for the calls in flight), and an open that finds the directory still
 * held — by a runtime of a process that is going away — waits for it rather than failing.
 */
class EngineManager(
    private val settings: SettingsRepository,
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val openRuntime: (MeshConfig) -> MeshClient,
    /** How long an open waits, in all, for a data directory another runtime holds. */
    private val lockWait: Duration = 10.seconds,
    private val lockRetry: Duration = 250.milliseconds,
) {
    data class State(
        val kind: String,
        val runtimeVersion: String,
        val source: String,
        /** Why the runtime could not be opened; null while it is open. */
        val failure: String? = null,
        /** Bumped on every reopen, so screens can drop what they cached. */
        val generation: Int = 0,
    ) {
        val available: Boolean get() = failure == null
    }

    @Volatile
    private var current: MeshClient = UnavailableMeshClient("the model runtime is starting")
    private val _state = MutableStateFlow(State("unavailable", "unavailable", settings.sourceUrl, "the model runtime is starting"))
    val state: StateFlow<State> = _state.asStateFlow()

    val client: MeshClient get() = current

    val meshDir: String = Files.join(platform.dataDir, "mesh")

    private var openedKey: Triple<String, String, String?>? = null
    private val opening = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)

    init {
        // The first open here, so the screens get the runtime at once; the later ones on the
        // scope, one at a time.
        val held = !open(final = false)
        scope.launch {
            if (held) reopenNow()
            val changed = settings.settings
                .map { Triple(settings.sourceUrl, it.sourceToken, settings.modelsCatalog) }
                .distinctUntilChanged()
                .filter { it != openedKey }
                .map { }
            merge(changed, requests.receiveAsFlow()).collect { reopenNow() }
        }
    }

    /** Opens the runtime again (after it failed, or to pick up a new source). */
    fun reopen() {
        requests.trySend(Unit)
    }

    /** Opens what the settings name, waiting up to [lockWait] for a data directory still held. */
    private suspend fun reopenNow() = opening.withLock {
        var tries = (lockWait / lockRetry).toInt()
        while (!open(final = tries-- <= 0)) delay(lockRetry)
    }

    /**
     * Closes the runtime that is open, then opens it on what the settings name. False when the
     * runtime's data directory is held by another runtime and [final] is false: then nothing
     * else changed, and the caller tries again.
     */
    private fun open(final: Boolean): Boolean {
        val source = settings.sourceUrl
        val token = settings.settings.value.sourceToken
        val catalog = settings.modelsCatalog
        // Before the next one opens: the runtime lets go of its data directory when closed,
        // after the calls in flight have returned.
        runCatching { current.close() }
        var reason: String? = null
        val next: MeshClient = try {
            openRuntime(MeshConfig(dataDir = meshDir, source = source, token = token.ifBlank { null }, catalog = catalog))
        } catch (t: Throwable) {
            if (!final && isHeld(t)) return false
            reason = t.message ?: t::class.simpleName ?: "the model runtime could not be opened"
            UnavailableMeshClient(reason)
        }
        current = next
        openedKey = Triple(source, token, catalog)
        _state.value = State(next.kind, next.runtimeVersion, source, reason, _state.value.generation + 1)
        return true
    }

    companion object {
        /** The runtime's data directory is open in another runtime (CAVS DB's repository lock). */
        fun isHeld(t: Throwable): Boolean = t.message?.contains("in use by another process") == true
    }
}
