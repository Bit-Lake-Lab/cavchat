package com.bitlakelab.iagallery.models

import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.Device
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.iagallery.catalog.Capability
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.catalog.DeviceFit
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.settings.Accelerator
import com.bitlakelab.iagallery.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
    data class Installed(val bytesOnDisk: Long, val loaded: Boolean, val manifestId: String) : ModelStatus
    data class Failed(val message: String) : ModelStatus
}

/**
 * Downloads, removes and loads models through the runtime, and keeps the status of every
 * catalog entry. A download is `ensure` on the model's name: the runtime fetches what it lacks
 * from the CAVS DB source, verifies it and loads it.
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
    private val _gpuFailed = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Models whose GPU failed in this run, with what the runtime said: they run on the CPU until
     * the app starts again, and the screens say so.
     */
    val gpuFailed: StateFlow<Map<String, String>> = _gpuFailed.asStateFlow()

    init {
        scope.launch {
            engines.state.distinctUntilChangedBy { it.generation }.collect { refresh() }
        }
        scope.launch {
            catalog.catalog.distinctUntilChangedBy { c -> c.models.map { it.id } }.collect { refresh() }
        }
    }

    fun statusOf(id: String): ModelStatus = _status.value[id] ?: ModelStatus.NotInstalled

    fun isInstalled(id: String) = statusOf(id) is ModelStatus.Installed

    /** Asks the runtime what is on the device. Entries being downloaded keep their progress. */
    suspend fun refresh() {
        val installed = runCatching { engines.client.installed() }.getOrElse { emptyList() }
        val byName = installed.associateBy { CatalogRepository.modelName(it.model) }
        _status.update { old ->
            catalog.catalog.value.models.associate { e ->
                val current = old[e.id]
                val i = byName[CatalogRepository.modelName(e.model)]
                e.id to when {
                    current is ModelStatus.Downloading && jobs[e.id]?.isActive == true -> current
                    i != null -> ModelStatus.Installed(i.bytesOnDisk, i.loaded, i.manifestId)
                    current is ModelStatus.Failed -> current
                    else -> ModelStatus.NotInstalled
                }
            }
        }
    }

    fun fit(entry: CatalogEntry): DeviceFit.Result = DeviceFit.check(entry, platform.totalRamBytes)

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
    fun download(entry: CatalogEntry) {
        if (jobs[entry.id]?.isActive == true) return
        jobs[entry.id] = scope.launch {
            try {
                prepare(entry).collect {}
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
            if (options.device == Device.Cpu || !isGpuFailure(t)) throw t
            markGpuFailed(entry, t)
            emitAll(ensure(entry, options.copy(device = Device.Cpu)))
        }

    /**
     * After a call on [entry] failed with [t]: true when the GPU it ran on failed. Then the model
     * is unloaded and loads on the CPU next ([prepare]); the caller makes it ready and tries again.
     */
    suspend fun fellBackFromGpu(entry: CatalogEntry, t: Throwable): Boolean {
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
                    val bytes = runCatching { engines.client.installed() }.getOrNull()
                        ?.firstOrNull { CatalogRepository.modelName(it.model) == CatalogRepository.modelName(entry.model) }
                        ?.bytesOnDisk ?: ev.bytesFetched
                    loadedOn.update { it + (entry.id to ev.device) }
                    set(entry.id, ModelStatus.Installed(bytes, true, ev.manifestId))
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
