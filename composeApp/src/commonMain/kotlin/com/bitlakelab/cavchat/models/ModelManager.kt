package com.bitlakelab.cavchat.models

import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.Device
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavchat.catalog.Capability
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.catalog.DeviceFit
import com.bitlakelab.cavchat.catalog.UnifiedCatalog
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.settings.Accelerator
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ModelStatus {
    data object NotInstalled : ModelStatus
    data class Downloading(val phase: String, val done: Long, val total: Long) : ModelStatus {
        val fraction: Float? get() = if (phase == "fetch" && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }
    /** [version]: the version installed (`v2`), empty when the runtime does not say. */
    data class Installed(val bytesOnDisk: Long, val loaded: Boolean, val manifestId: String, val version: String = "") : ModelStatus
    data class Failed(val message: String) : ModelStatus
}

/**
 * Downloads, removes and loads models through the runtime, and keeps the status of every
 * catalog entry. A download is `ensure` on the model's name: the runtime fetches what it lacks
 * from the CAVS DB source, verifies it and loads it.
 *
 * The status follows the runtime's [RuntimeEvent]s, so it shows what any app does: on desktop the
 * runtime is shared with CavCode, and a model it downloads or removes shows here as it happens.
 */
class ModelManager(
    private val engines: EngineManager,
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
    private val platform: Platform,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow<Map<String, ModelStatus>>(emptyMap())
    val status: StateFlow<Map<String, ModelStatus>> = _status.asStateFlow()
    private val jobs = mutableMapOf<String, Job>()
    /** What each loaded model computes on, as the runtime said (`cpu`, `vulkan`, `metal`…). */
    private val loadedOn = MutableStateFlow<Map<String, String>>(emptyMap())

    /** What each loaded model computes on, by catalog id, as the runtime said; empty where it does not say. */
    val loadedDevices: StateFlow<Map<String, String>> = loadedOn.asStateFlow()
    private val _gpuFailed = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Models whose GPU failed in this run, with what the runtime said: they run on the CPU until
     * the app starts again, and the screens say so.
     */
    val gpuFailed: StateFlow<Map<String, String>> = _gpuFailed.asStateFlow()

    private val _resident = MutableStateFlow<Set<String>>(emptySet())
    private val _loading = MutableStateFlow<String?>(null)
    private val _connected = MutableStateFlow(false)

    /** The catalog ids of the models in memory now, whichever app loaded them. */
    val resident: StateFlow<Set<String>> = _resident.asStateFlow()

    /** The catalog id of the model being loaded, if any. */
    val loading: StateFlow<String?> = _loading.asStateFlow()

    /** Whether the runtime's events reach the app (desktop: the link to the shared runtime is up). */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    /**
     * The installed models whose catalog entry has moved to a newer version: the runtime says so,
     * or the installed version differs from the one the catalog's reference names. [update]
     * downloads it.
     */
    val updates: StateFlow<Set<String>> = combine(_status, catalog.catalog, catalog.runtimeUpdates) { st, c, fromRuntime ->
        c.models.filter { e ->
            val s = st[e.id] as? ModelStatus.Installed ?: return@filter false
            val wanted = e.ref?.let(UnifiedCatalog::versionOf)
            e.id in fromRuntime || (wanted != null && s.version.isNotEmpty() && s.version != wanted)
        }.map { it.id }.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    fun updateAvailable(entry: CatalogEntry): Boolean = entry.id in updates.value

    /** Downloads the catalog's newer version of an installed model (see [updates]). */
    fun update(entry: CatalogEntry) {
        val o = ensureOptions(entry)
        download(entry, o.copy(engineArgs = o.engineArgs + (EnsureArgs.UPDATE to "1")))
    }

    /** Downloads the runtime reports (any app's), by catalog id, until they end. */
    private val activePulls = MutableStateFlow<Set<String>>(emptySet())

    /** What the runtime said was installed last, by model name. */
    @kotlin.concurrent.Volatile
    private var lastInstalled: Map<String, InstalledModel>? = null

    init {
        scope.launch {
            engines.state.distinctUntilChangedBy { it.generation }.collect { refresh() }
        }
        scope.launch {
            catalog.catalog.distinctUntilChangedBy { c -> c.models.map { it.id to it.model } }.collect { refresh() }
        }
        scope.launch {
            engines.state.distinctUntilChangedBy { it.generation }.collectLatest {
                // the events of the engine open now, again after a failure, until it is replaced
                while (true) {
                    try {
                        engines.client.events().collect { onEvent(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                    _connected.value = false
                    delay(EVENTS_RETRY_MS)
                }
            }
        }
    }

    private fun entryFor(model: String): CatalogEntry? {
        val name = CatalogRepository.modelName(model)
        return catalog.catalog.value.models.firstOrNull { it.id == model || CatalogRepository.modelName(it.model) == name }
    }

    private fun onEvent(ev: RuntimeEvent) {
        when (ev) {
            is RuntimeEvent.Connection -> {
                _connected.value = ev.connected
                // a snapshot follows; the downloads still running report again
                if (ev.connected) activePulls.value = emptySet()
            }
            is RuntimeEvent.Installed -> {
                _connected.value = true
                apply(ev.models)
            }
            is RuntimeEvent.Pull -> {
                val e = entryFor(ev.model) ?: return
                activePulls.update { it + e.id }
                if (!isInstalled(e.id) || ev.phase == "fetch") set(e.id, ModelStatus.Downloading(ev.phase, ev.done, ev.total))
            }
            is RuntimeEvent.PullDone -> {
                val e = entryFor(ev.model) ?: return
                activePulls.update { it - e.id }
                scope.launch { refresh() }
            }
            is RuntimeEvent.PullError -> {
                val e = entryFor(ev.model) ?: return
                activePulls.update { it - e.id }
                // this app's own download reports its failure itself
                if (jobs[e.id]?.isActive == true) return
                if (statusOf(e.id) is ModelStatus.Downloading) {
                    set(e.id, if (ev.code == "cancelled") ModelStatus.NotInstalled else ModelStatus.Failed(ev.message))
                }
                scope.launch { refresh() }
            }
            is RuntimeEvent.Status -> {
                val ids = ev.resident.mapNotNull { entryFor(it)?.id }.toSet()
                _resident.value = ids
                _loading.value = ev.loading?.let { entryFor(it)?.id ?: it }
                _status.update { m ->
                    m.mapValues { (id, s) -> if (s is ModelStatus.Installed && s.loaded != (id in ids)) s.copy(loaded = id in ids) else s }
                }
            }
            RuntimeEvent.CatalogChanged -> scope.launch { catalog.refresh() }
        }
    }

    fun statusOf(id: String): ModelStatus = _status.value[id] ?: ModelStatus.NotInstalled

    fun isInstalled(id: String) = statusOf(id) is ModelStatus.Installed

    /** Asks the runtime what is on the device. Entries being downloaded keep their progress. */
    suspend fun refresh() {
        val installed = try {
            engines.client.installed()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // the runtime cannot say now: keep what it said last, if it said anything
            lastInstalled?.values?.toList() ?: emptyList()
        }
        apply(installed)
    }

    /** The statuses for [installed], what the runtime says is on the device now. */
    private fun apply(installed: List<InstalledModel>) {
        val byName = installed.associateBy { CatalogRepository.modelName(it.model) }
        lastInstalled = byName
        val pulling = activePulls.value
        _status.update { old ->
            catalog.catalog.value.models.associate { e ->
                val current = old[e.id]
                val i = byName[CatalogRepository.modelName(e.model)] ?: byName[e.id]
                e.id to when {
                    current is ModelStatus.Downloading && (jobs[e.id]?.isActive == true || e.id in pulling) -> current
                    i != null -> ModelStatus.Installed(i.bytesOnDisk, i.loaded || e.id in _resident.value, i.manifestId, versionOf(i))
                    current is ModelStatus.Failed -> current
                    else -> ModelStatus.NotInstalled
                }
            }
        }
    }

    fun fit(entry: CatalogEntry): DeviceFit.Result = DeviceFit.check(entry, platform.totalRamBytes)

    /** The device's memory, for picking a model that fits. */
    val deviceRamBytes: Long get() = platform.totalRamBytes

    fun needsLicense(entry: CatalogEntry): Boolean =
        entry.license?.mustAccept == true && entry.license.id !in settings.settings.value.acceptedLicenses

    fun acceptLicense(entry: CatalogEntry) {
        val id = entry.license?.id ?: return
        settings.update { it.copy(acceptedLicenses = it.acceptedLicenses + id) }
    }

    fun ensureOptions(entry: CatalogEntry): EnsureOptions {
        val config = settings.modelConfig(entry)
        return EnsureOptions(
            // the runtime's own engine: with llama-server on PATH, auto would pick llama.cpp, which
            // does not run Gemma 4 with its towers
            engine = "native",
            device = when {
                // the runtime runs encoders (embeddings), speech and segmentation on the CPU only:
                // MESH-E-UNSUPPORTED on the GPU, whatever the catalog's devices say
                !entry.has(Capability.TEXT) && CPU_ONLY.any { entry.has(it) } -> Device.Cpu
                config.accelerator == Accelerator.Cpu -> Device.Cpu
                entry.id in _gpuFailed.value -> Device.Cpu
                config.accelerator == Accelerator.Gpu -> Device.Gpu
                else -> Device.Auto
            },
            threads = settings.settings.value.threads.takeIf { it > 0 },
            context = entry.defaults.maxContext?.coerceAtMost(MAX_CONTEXT),
        )
    }

    /** Starts (or joins) the download of [entry]. The licence must have been accepted. */
    fun download(entry: CatalogEntry) = download(entry, ensureOptions(entry))

    private fun download(entry: CatalogEntry, options: EnsureOptions) {
        if (jobs[entry.id]?.isActive == true) return
        jobs[entry.id] = scope.launch {
            try {
                prepare(entry, options).collect {}
            } catch (e: CancellationException) {
                set(entry.id, ModelStatus.NotInstalled)
                refresh()
                throw e
            } catch (t: Throwable) {
                set(entry.id, ModelStatus.Failed(describe(t)))
            } finally {
                jobs.remove(entry.id)
            }
        }
    }

    fun cancel(entry: CatalogEntry) {
        jobs[entry.id]?.cancel()
    }

    /**
     * The runtime's `ensure` for [entry], updating the entry's status as it goes: fetches what is
     * missing, then loads. Screens collect it to make a model ready before using it. A load the
     * GPU fails is made again on the CPU (see [gpuFailed]).
     */
    fun prepare(entry: CatalogEntry, options: EnsureOptions = ensureOptions(entry)): Flow<EnsureEvent> =
        ensure(entry, options).catch { t ->
            if (!picksDevice || options.device == Device.Cpu || !isGpuFailure(t)) throw t
            markGpuFailed(entry, t)
            emitAll(ensure(entry, options.copy(device = Device.Cpu)))
        }

    /**
     * After a call on [entry] failed with [t]: true when the GPU it ran on failed. Then the model
     * is unloaded and loads on the CPU next ([prepare]); the caller makes it ready and tries again.
     */
    suspend fun fellBackFromGpu(entry: CatalogEntry, t: Throwable): Boolean {
        if (!picksDevice) return false
        val on = loadedOn.value[entry.id] ?: return false
        if (on == "cpu" || !isGpuFailure(t)) return false
        markGpuFailed(entry, t)
        unload(entry)
        return true
    }

    private fun markGpuFailed(entry: CatalogEntry, t: Throwable) {
        loadedOn.update { it - entry.id }
        _gpuFailed.update { it + (entry.id to describe(t)) }
    }

    /** Whether the app chooses where models run (not with the runtime the computer's apps share). */
    val picksDevice: Boolean get() = engines.client.picksDevice

    /** The user picked a device for [entry] again: it may try the GPU again. */
    fun forgetGpuFailure(entry: CatalogEntry) {
        _gpuFailed.update { it - entry.id }
    }

    private fun ensure(entry: CatalogEntry, options: EnsureOptions): Flow<EnsureEvent> =
        engines.client.ensure(entry.model, options).onEach { ev ->
            when (ev) {
                is EnsureEvent.Progress -> if (!isInstalled(entry.id) || ev.phase == "fetch") {
                    set(entry.id, ModelStatus.Downloading(ev.phase, ev.done, ev.total))
                }
                is EnsureEvent.Ready -> {
                    val installed = runCatching { engines.client.installed() }.getOrNull()
                        ?.firstOrNull { CatalogRepository.modelName(it.model) == CatalogRepository.modelName(entry.model) }
                    loadedOn.update { it + (entry.id to ev.device) }
                    set(entry.id, ModelStatus.Installed(installed?.bytesOnDisk ?: ev.bytesFetched, true, ev.manifestId, installed?.let(::versionOf).orEmpty()))
                }
            }
        }

    suspend fun delete(entry: CatalogEntry): Long {
        cancel(entry)
        val freed = runCatching { engines.client.remove(entry.model) }.getOrElse { 0L }
        loadedOn.update { it - entry.id }
        set(entry.id, ModelStatus.NotInstalled)
        refresh()
        return freed
    }

    suspend fun unload(entry: CatalogEntry) {
        loadedOn.update { it - entry.id }
        runCatching { engines.client.unload(entry.model) }
        refresh()
    }

    private fun set(id: String, s: ModelStatus) = _status.update { it + (id to s) }

    companion object {
        /** The context the app asks for at most: enough for every feature, kind to phone memory. */
        const val MAX_CONTEXT = 8192

        /**
         * The version an installed model is at: the shared runtime gives it (`v2`); the embedded
         * one names the model by the reference it resolved (`gemma-4-e4b-it@v2#…`).
         */
        fun versionOf(i: InstalledModel): String =
            UnifiedCatalog.versionOf(i.model) ?: i.manifestId.takeIf { it.matches(Regex("v\\d+")) }.orEmpty()

        /** How long to wait before listening to the runtime's events again after they stopped. */
        const val EVENTS_RETRY_MS = 1_000L

        private val CPU_ONLY = listOf(Capability.EMBED, Capability.TRANSCRIBE, Capability.SPEAK, Capability.SEGMENT)

        /**
         * The runtime failed on the GPU: its driver, its memory or a kernel (the native engine says
         * "the GPU failed"), a panic in the runtime, or the GPU refusing the model.
         */
        fun isGpuFailure(t: Throwable): Boolean =
            t is CavsMeshException && (t.code == "MESH-E-INTERNAL" || t.message.orEmpty().contains("GPU"))

        fun describe(t: Throwable): String = when (t) {
            is CavsMeshException -> "${t.message} (${t.code})"
            else -> t.message ?: t::class.simpleName ?: "failed"
        }
    }
}
