package com.bitlakelab.iagallery.engine

import com.bitlakelab.cavs.mesh.CavsMesh
import com.bitlakelab.cavs.mesh.MeshConfig
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.settings.EngineMode
import com.bitlakelab.iagallery.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns the [MeshClient] the app talks to: the CAVS Mesh runtime opened on the configured
 * source, or the demo engine when the user picks it or the runtime cannot be opened.
 * Reopens when the source or the engine mode changes.
 */
class EngineManager(
    private val settings: SettingsRepository,
    private val platform: Platform,
    scope: CoroutineScope,
    private val openRuntime: (MeshConfig) -> MeshClient = { SdkMeshClient(CavsMesh.open(it)) },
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

    private var current: MeshClient = DemoMeshClient(null)
    private val _state = MutableStateFlow(State("demo", "demo", settings.sourceUrl))
    val state: StateFlow<State> = _state.asStateFlow()

    val client: MeshClient get() = current

    val meshDir: String = Files.join(platform.dataDir, "mesh")

    private var openedKey: Triple<EngineMode, String, String>? = null

    init {
        open()
        scope.launch {
            settings.settings.map { Triple(it.engineMode, settings.sourceUrl, it.sourceToken) }.distinctUntilChanged().collect { key ->
                if (key != openedKey) open()
            }
        }
    }

    fun reopen() = open()

    private fun open() {
        val mode = settings.settings.value.engineMode
        val source = settings.sourceUrl
        val token = settings.settings.value.sourceToken
        val previous = current
        var reason: String? = null
        val next: MeshClient = if (mode == EngineMode.Demo) {
            demo()
        } else {
            try {
                Files.mkdirs(meshDir)
                openRuntime(MeshConfig(dataDir = meshDir, source = source, token = token.ifBlank { null }))
            } catch (t: Throwable) {
                reason = t.message ?: t::class.simpleName ?: "the runtime could not be opened"
                demo()
            }
        }
        current = next
        openedKey = Triple(mode, source, token)
        _state.value = State(next.kind, next.runtimeVersion, source, reason, _state.value.generation + 1)
        if (previous !== next) runCatching { previous.close() }
    }

    private fun demo() = DemoMeshClient(Files.join(platform.dataDir, "demo-installed.json"))
}
