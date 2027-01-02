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
import com.bitlakelab.cavchat.engine.InstallErrors
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.InstallPhase
import com.bitlakelab.cavchat.engine.LinkAsk
import com.bitlakelab.cavchat.engine.LinkReport
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.RuntimeInfo
import com.bitlakelab.cavchat.engine.meshCode
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavchat.platform.Os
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

sealed interface ModelStatus {
    data object NotInstalled : ModelStatus
    /** An install under way; [phase] is one of [InstallPhase.ALL]. */
    data class Downloading(val phase: String, val done: Long, val total: Long) : ModelStatus {
        val fraction: Float? get() = if (InstallPhase.counted(phase) && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }
    /** [version]: the version installed (`v2`), empty when the runtime does not say. */
    data class Installed(val bytesOnDisk: Long, val loaded: Boolean, val manifestId: String, val version: String = "") : ModelStatus
    /**
     * The install failed: [message] in plain words, [code] the runtime's, [action] what the user
     * can do about it ([InstallErrors]).
     */
    data class Failed(
        val message: String,
        val code: String? = null,
        val action: InstallErrors.Action = InstallErrors.Action.Retry,
    ) : ModelStatus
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

    private val _runtime = MutableStateFlow(RuntimeInfo())

    /**
     * What the runtime open now says it can do: with [RuntimeInfo.sources], models come from
     * their publishers and the screens show where from, the licence text and the install steps.
     */
    val runtime: StateFlow<RuntimeInfo> = _runtime.asStateFlow()

    /**
     * The installed models whose catalog entry has moved to a newer version: the runtime says so,
     * or the installed version differs from the one the catalog's reference names. [update]
     * downloads it.
     *
     * A catalog v5 model (no reference) is the runtime's to tell (`update_available`): the
     * embedded runtime names what it installed by its store's version (`name@v2` for the catalog's
     * version 1), which is not the catalog's. A version this runtime is too old for is not offered
     * ([needsNewerRuntime]): the model stays at the version installed.
     */
    val updates: StateFlow<Set<String>> = combine(_status, catalog.catalog, catalog.runtimeUpdates, _runtime) { st, c, fromRuntime, rt ->
        c.models.filter { e ->
            // a retired model is offered no new version: removal only
            if (e.retired) return@filter false
            if (e.needsNewerRuntime(rt.importer)) return@filter false
            val s = st[e.id] as? ModelStatus.Installed ?: return@filter false
            val wanted = e.ref?.let(UnifiedCatalog::versionOf)
            e.id in fromRuntime || (wanted != null && s.version.isNotEmpty() && s.version != wanted)
        }.map { it.id }.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    private suspend fun refreshRuntimeInfo() {
        _runtime.value = try {
            engines.client.runtimeInfo()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            RuntimeInfo()
        }
    }

    /**
     * Whether this runtime is too old to install [entry]: it asks for a newer importer, or for a
     * feature the runtime says it lacks (`missing_features`).
     */
    fun needsNewerRuntime(entry: CatalogEntry): Boolean = entry.needsNewerRuntime(_runtime.value.importer)

    /** The licence text [entry]'s publisher ships, read through the runtime; null when it cannot say. */
    suspend fun licenseText(entry: CatalogEntry): String? = try {
        engines.client.licenseText(entry.model)?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    fun updateAvailable(entry: CatalogEntry): Boolean = entry.id in updates.value

    /**
     * What updating [entry] downloads: the runtime's count (`update_bytes`: with an index, only
     * the files and tensors this device lacks), else the version's download size; 0 when unknown.
     */
    fun updateBytes(entry: CatalogEntry, counted: Map<String, Long> = catalog.updateBytes.value): Long =
        counted[entry.id] ?: entry.downloadBytes.takeIf { it > 0 } ?: entry.sizeBytes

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
            engines.state.distinctUntilChangedBy { it.generation }.collect {
                refresh()
                refreshRuntimeInfo()
            }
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
                // a snapshot follows; the downloads still running report again. The runtime may be
                // another one now (an upgrade), with other features.
                if (ev.connected) {
                    activePulls.value = emptySet()
                    scope.launch { refreshRuntimeInfo() }
                }
            }
            is RuntimeEvent.Installed -> {
                _connected.value = true
                apply(ev.models)
                forgetLinks()
            }
            is RuntimeEvent.Pull -> {
                val e = entryFor(ev.model) ?: return
                activePulls.update { it + e.id }
                val phase = InstallPhase.normalize(ev.phase)
                if (!isInstalled(e.id) || phase in InstallPhase.INSTALL_ONLY) set(e.id, ModelStatus.Downloading(phase, ev.done, ev.total))
            }
            is RuntimeEvent.PullDone -> {
                val e = entryFor(ev.model) ?: return
                activePulls.update { it - e.id }
                // a pull installs the catalog's version: an update the runtime reported is done;
                // a conversion again keeps the version installed, and its update if it has one
                if (keptVersion(e, ev.version)) catalog.reconverted(e.id) else catalog.installedCurrent(e.id)
                scope.launch { refresh() }
            }
            is RuntimeEvent.PullError -> {
                val e = entryFor(ev.model) ?: return
                activePulls.update { it - e.id }
                // this app's own download reports its failure itself
                if (jobs[e.id]?.isActive == true) return
                if (statusOf(e.id) is ModelStatus.Downloading) {
                    val code = InstallErrors.codeOf(ev.code, ev.message)
                    // a load that was stopped: the model is still installed, as the refresh below says
                    if (ev.code != "cancelled" || lastInstalled?.containsKey(CatalogRepository.modelName(e.model)) != true) set(e.id, if (ev.code == "cancelled") ModelStatus.NotInstalled else failed(
                        InstallErrors.describe(code, ev.message, e, ev.bytesNeeded, ev.bytesFree, ev.reason), code,
                    ))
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
            return apply(lastInstalled?.values?.toList() ?: emptyList())
        }
        apply(installed)
        forgetLinks()
    }

    /**
     * The statuses for [installed], what the runtime says is on the device now. A model no entry
     * names first becomes an entry of its own ([Leftovers]), to be removed.
     */
    private fun apply(installed: List<InstalledModel>) {
        catalog.linkedOnDevice(installed.mapNotNull { engines.client.linkedEntry(it.model) })
        catalog.leftOnDevice(Leftovers.of(catalog.catalog.value, installed, engines.client::installedName))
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

    /**
     * Forgets the models added from a link that are neither on the device nor on their way: one
     * removed (here or in CavCode), or whose install was cancelled. A failed one stays while the
     * app is open, to be tried again.
     */
    private fun forgetLinks() {
        val pending = settings.settings.value.pendingInstalls
        catalog.keepLinked { id -> statusOf(id) != ModelStatus.NotInstalled || id in pending || jobs[id]?.isActive == true }
    }

    /** Reads what a link holds, downloading nothing ([LinkReport]). */
    suspend fun resolveLink(ask: LinkAsk): LinkReport = engines.client.resolveLink(ask)

    /** Lists the model of a link and installs it, as the ones of the catalog. */
    fun addFromLink(entry: CatalogEntry) {
        // pending first: what is neither installed nor pending is forgotten
        setPending(entry.id, true)
        catalog.addLinked(entry)
        download(entry)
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
                // On auto the runtime loads the whole model on the GPU to see which one it is, and
                // drops it for the CPU on every phone's (only Metal and discrete GPUs outrun it):
                // the weights twice in memory, which a large model does not survive.
                platform.os == Os.Android -> Device.Cpu
                else -> Device.Auto
            },
            threads = settings.settings.value.threads.takeIf { it > 0 },
            context = entry.defaults.maxContext?.coerceAtMost(MAX_CONTEXT),
            engineArgs = entry.link?.let { mapOf(EnsureArgs.LINK to LinkAsk(it.url, it.file).json().toString()) }.orEmpty(),
        )
    }

    /** Starts (or joins) the download of [entry]. The licence must have been accepted. */
    fun download(entry: CatalogEntry) = download(entry, ensureOptions(entry))

    private fun download(entry: CatalogEntry, options: EnsureOptions) {
        if (jobs[entry.id]?.isActive == true) return
        // remembered until it ends, so an app closed mid-install goes on with it when it starts again
        setPending(entry.id, true)
        jobs[entry.id] = scope.launch {
            try {
                prepare(entry, options).collect {}
                setPending(entry.id, false)
            } catch (e: CancellationException) {
                // the user cancelled (a scope that ends with the app keeps it pending)
                if (cancelled.remove(entry.id)) setPending(entry.id, false)
                set(entry.id, ModelStatus.NotInstalled)
                refresh()
                throw e
            } catch (t: Throwable) {
                val code = InstallErrors.codeOf(t.meshCode(), t.message.orEmpty())
                if (!InstallErrors.resumable(code)) setPending(entry.id, false)
                set(entry.id, failed(InstallErrors.describe(t, entry), code))
            } finally {
                jobs.remove(entry.id)
                if (entry.link != null) forgetLinks()
            }
        }
    }

    /** Ids whose download the user cancelled, so its end forgets it rather than resuming it. */
    private val cancelled = mutableSetOf<String>()

    /**
     * Stops the install of [entry]. One another app started (CavCode, on the shared runtime) is
     * stopped too, as both apps do it: by removing the model, which it is not yet (MODELS.md §4).
     */
    fun cancel(entry: CatalogEntry) {
        val job = jobs[entry.id]
        if (job == null) {
            setPending(entry.id, false)
            val name = CatalogRepository.modelName(entry.model)
            val installedNow = lastInstalled?.let { name in it || entry.id in it } ?: true
            if (statusOf(entry.id) is ModelStatus.Downloading && !installedNow) {
                scope.launch { runCatching { engines.client.remove(entry.model) } }
            }
            return
        }
        cancelled += entry.id
        job.cancel()
    }

    private fun setPending(id: String, pending: Boolean) = settings.update { s ->
        when {
            pending && id !in s.pendingInstalls -> s.copy(pendingInstalls = s.pendingInstalls + id)
            !pending && id in s.pendingInstalls -> s.copy(pendingInstalls = s.pendingInstalls - id)
            else -> s
        }
    }

    /**
     * Goes on with the installs this app had started when it last closed (SOURCES.md §5: the
     * runtime resumes from the partial downloads it kept). Run once the catalog is in. An id the
     * catalog no longer offers, or already installed, is forgotten.
     */
    suspend fun resumeInstalls() {
        val pending = settings.settings.value.pendingInstalls
        // no runtime to resume them with (it could not open): they stay for the next start
        if (pending.isEmpty() || !engines.state.value.available) return
        refresh()
        for (id in pending) {
            val e = catalog.entry(id)
            when {
                e == null || !e.downloadable || isInstalled(id) -> setPending(id, false)
                jobs[id]?.isActive == true -> Unit
                else -> download(e)
            }
        }
    }

    /**
     * The runtime's `ensure` for [entry], updating the entry's status as it goes: fetches what is
     * missing, then loads. Screens collect it to make a model ready before using it. A load the
     * GPU fails is made again on the CPU (see [gpuFailed]); a failure of the install is not the
     * GPU's ([isGpuFailure]).
     *
     * One at a time for a model: one asked for while another is under way (the chat readying the
     * model while the person updates it) starts when that one ends. Two installs of one model at
     * once would write the same download, and the one that ends first deletes it under the other.
     *
     * A copy the runtime refuses until it is converted again (`MESH-E-RECONVERT`, its catalog
     * newer than the copy the app read) is converted then when that downloads nothing
     * ([mustReconvert]); otherwise the failure stands and the user is asked.
     */
    fun prepare(entry: CatalogEntry, options: EnsureOptions = ensureOptions(entry)): Flow<EnsureEvent> = flow {
        val options = reconverting(entry, withinRuntime(entry, options))
        makeRoom(entry)
        asking.update { it + (entry.id to (it[entry.id] ?: 0) + 1) }
        try {
            flight(entry.id).withLock { emitAll(ensureOnce(entry, options)) }
        } finally {
            asking.update { it + (entry.id to (it[entry.id] ?: 1) - 1) }
        }
    }

    /** The [ensure] of [prepare], with what it does when it fails or is stopped. */
    private fun ensureOnce(entry: CatalogEntry, options: EnsureOptions): Flow<EnsureEvent> = flow {
        val wasLoaded = isLoaded(entry.id)
        // an ensure starts by resolving, and says `load` before it loads
        var phase = InstallPhase.RESOLVE
        try {
            emitAll(
                ensure(entry, options)
                    .onEach {
                        if (it is EnsureEvent.Progress) phase = InstallPhase.normalize(it.phase)
                        if (phase == InstallPhase.LOAD) loads.update { l -> l + entry.id }
                    }
                    .catch { t ->
                        if (EnsureArgs.RECONVERT !in options.engineArgs && mustReconvert(entry, t)) {
                            emitAll(ensure(entry, options.copy(engineArgs = options.engineArgs + (EnsureArgs.RECONVERT to "1"))))
                            return@catch
                        }
                        if (!picksDevice || options.device == Device.Cpu || !isGpuFailure(t, phase)) throw t
                        markGpuFailed(entry, t)
                        emitAll(ensure(entry, options.copy(device = Device.Cpu)))
                    },
            )
        } catch (c: CancellationException) {
            // The runtime ends a load it began: what was stopped does not stay in memory, unless
            // someone else waits for the model (this caller is the one still counted).
            if (ensureLoads && phase == InstallPhase.LOAD && !wasLoaded && (asking.value[entry.id] ?: 0) <= 1) {
                withContext(NonCancellable) { unload(entry) }
            }
            throw c
        } finally {
            loads.update { it - entry.id }
        }
    }

    /** Whether making an installed model ready loads it into memory (the runtime embedded in the app). */
    val ensureLoads: Boolean get() = engines.client.ensureLoads

    private fun isLoaded(id: String) = (statusOf(id) as? ModelStatus.Installed)?.loaded == true

    /** Whether this app is installing (or updating) the model [id] now. */
    fun installing(id: String): Boolean = jobs[id]?.isActive == true

    /** The models the runtime is loading, and how many callers are making each one ready. */
    private val loads = MutableStateFlow<Set<String>>(emptySet())
    private val asking = MutableStateFlow<Map<String, Int>>(emptyMap())

    /**
     * Before the chat model [entry] loads into the app's own memory: the others leave it, one
     * whose load is ending included. Two large models at once do not fit a phone.
     */
    private suspend fun makeRoom(entry: CatalogEntry) {
        if (!ensureLoads || !isInstalled(entry.id) || !entry.has(Capability.TEXT)) return
        loads.first { (it - entry.id).isEmpty() }
        catalog.catalog.value.models.filter { it.id != entry.id && it.has(Capability.TEXT) && isLoaded(it.id) }.forEach { unload(it) }
    }

    /**
     * [options] as this runtime can carry them out for [entry]. When the catalog's version of
     * [entry] needs a newer runtime ([needsNewerRuntime]), an installed model loads at the
     * version it has, with no update asked (which would fail and mark it so); one not installed
     * fails as the runtime would refuse it (`MESH-E-ENGINE-TOO-OLD`).
     */
    private fun withinRuntime(entry: CatalogEntry, options: EnsureOptions): EnsureOptions {
        if (!needsNewerRuntime(entry)) return options
        // what is installed is not known yet: the runtime decides
        if (lastInstalled == null || isInstalled(entry.id)) {
            return options.copy(update = false, engineArgs = options.engineArgs - EnsureArgs.UPDATE)
        }
        throw InstallFailure(
            InstallErrors.ENGINE_TOO_OLD,
            "${entry.id} version ${entry.catalogVersion ?: "?"} needs " +
                if (entry.missingFeatures.isNotEmpty()) "the runtime features ${entry.missingFeatures.joinToString()}" else "importer ${entry.importerMin}",
        )
    }

    /**
     * [options] with [entry] converted again first when the runtime says its stored copy is
     * older than the entry's `importer_min` ([needsReconvert]): at the version installed. A copy
     * converted again from what the device holds (`reconvert_bytes` 0) is converted by itself; one
     * whose conversion downloads is converted only when the user asks ([reconvert],
     * [asksToReconvert]), and is not loaded until then. An update converts anyway, as it installs.
     */
    private fun reconverting(entry: CatalogEntry, options: EnsureOptions): EnsureOptions {
        if (!needsReconvert(entry) || options.update || EnsureArgs.UPDATE in options.engineArgs) return options
        if (EnsureArgs.RECONVERT in options.engineArgs) return options
        if (asksToReconvert(entry)) {
            throw InstallFailure(InstallErrors.RECONVERT, "${entry.id} has to be converted again, which downloads its files again")
        }
        return options.copy(engineArgs = options.engineArgs + (EnsureArgs.RECONVERT to "1"))
    }

    /** Whether [entry]'s installed copy has to be converted again before it loads (the runtime's `reconvert`). */
    fun needsReconvert(entry: CatalogEntry): Boolean = entry.id in catalog.runtimeReconverts.value

    /**
     * Whether converting [entry] again downloads anything (the runtime's `reconvert_bytes` is not
     * `0`, or it does not say), so the user starts it ([reconvert]), as an update: CavChat never
     * downloads without asking.
     */
    fun asksToReconvert(entry: CatalogEntry): Boolean =
        needsReconvert(entry) && catalog.runtimeReconverts.value[entry.id] != 0L

    /** The installed ids whose conversion again the user starts ([asksToReconvert]), as they change. */
    val reconverts: StateFlow<Set<String>> = catalog.runtimeReconverts
        .map { marked -> marked.filterValues { it != 0L }.keys }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** What converting [entry] again downloads, as the runtime counts it (`reconvert_bytes`); 0 when it does not say. */
    fun reconvertBytes(entry: CatalogEntry): Long = catalog.runtimeReconverts.value[entry.id] ?: 0L

    /** Converts [entry]'s installed copy again, at its version, when the user asks ([asksToReconvert]). */
    fun reconvert(entry: CatalogEntry) {
        val o = ensureOptions(entry)
        download(entry, o.copy(engineArgs = o.engineArgs + (EnsureArgs.RECONVERT to "1")))
    }

    /**
     * After a call on [entry] failed with [t]: true when the runtime refused to load it until it is
     * converted again (`MESH-E-RECONVERT`) and that needs nothing downloaded. Then the next
     * [prepare] converts it; the caller makes it ready and tries again. One that downloads is
     * marked for the user to start ([asksToReconvert]), with what it downloads when the runtime
     * says.
     */
    suspend fun mustReconvert(entry: CatalogEntry, t: Throwable): Boolean {
        if (!isReconvert(t) || needsReconvert(entry)) return false
        catalog.mustReconvert(entry.id)
        return !asksToReconvert(entry)
    }

    private fun isReconvert(t: Throwable): Boolean {
        val code = when (t) {
            is InstallFailure -> t.code
            is CavsMeshException -> t.code
            else -> null
        }
        return InstallErrors.codeOf(code, t.message.orEmpty()) == InstallErrors.RECONVERT
    }

    /** What lets one [prepare] of a model run at a time, by catalog id. */
    private val flights = MutableStateFlow<Map<String, Mutex>>(emptyMap())

    private fun flight(id: String): Mutex =
        flights.updateAndGet { if (id in it) it else it + (id to Mutex()) }.getValue(id)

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
                is EnsureEvent.Progress -> InstallPhase.normalize(ev.phase).let { phase ->
                    if (!isInstalled(entry.id) || phase in InstallPhase.INSTALL_ONLY) {
                        set(entry.id, ModelStatus.Downloading(phase, ev.done, ev.total))
                    }
                }
                is EnsureEvent.Ready -> {
                    if (EnsureArgs.RECONVERT in options.engineArgs) catalog.reconverted(entry.id)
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

    private fun failed(p: InstallErrors.Problem, code: String?) = ModelStatus.Failed(p.text, code, p.action)

    companion object {
        /** The context the app asks for at most: enough for every feature, kind to phone memory. */
        const val MAX_CONTEXT = 8192

        /**
         * The version an installed model is at: the shared runtime gives it (`v2`); the embedded
         * one names the model by the reference it resolved (`gemma-4-e4b-it@v2#…`), and a catalog
         * v5 model by its id with the catalog's version beside it.
         */
        fun versionOf(i: InstalledModel): String =
            i.catalogVersion?.let { "v$it" }
                ?: UnifiedCatalog.versionOf(i.model)
                ?: i.manifestId.takeIf { it.matches(Regex("v\\d+")) }
                // catalog v5 numbers versions (`1`); the runtime may say so as a bare number
                ?: i.manifestId.takeIf { it.matches(Regex("\\d+")) }?.let { "v$it" }
                ?: ""

        /** How long to wait before listening to the runtime's events again after they stopped. */
        const val EVENTS_RETRY_MS = 1_000L

        private val CPU_ONLY = listOf(Capability.EMBED, Capability.TRANSCRIBE, Capability.SPEAK, Capability.SEGMENT)

        /**
         * Whether [t] means the GPU failed under a model: its driver, its memory or a kernel (the
         * native engine's "the GPU failed: …"), the GPU refusing the model (an error naming it), or
         * a panic in the runtime (MESH-E-INTERNAL), but not an I/O error (`os error N`), which is
         * about files.
         *
         * [phase] is where an ensure was when it failed: only a failure while loading counts, never
         * one of the install (resolve, download, verify, convert, check, cleanup), whose errors are
         * about the network and files. An update that raced another install of the same model
         * ended there with MESH-E-INTERNAL for the download the other had deleted. `null`: while
         * generating.
         */
        fun isGpuFailure(t: Throwable, phase: String? = null): Boolean {
            if (t !is CavsMeshException) return false
            if (phase != null && InstallPhase.normalize(phase) != InstallPhase.LOAD) return false
            val message = t.message.orEmpty()
            if (message.contains("GPU")) return true
            return t.code == "MESH-E-INTERNAL" && !IO_ERROR.containsMatchIn(message)
        }

        private val IO_ERROR = Regex("""\(os error \d+\)""")

        /**
     * Whether a pull of [entry] that ended at [version] (as the runtime reports it) kept an
     * installed version other than the catalog's: a conversion again, not an update. A
     * version that is not a number (an embedded runtime's manifest id) says nothing.
     */
    internal fun keptVersion(entry: CatalogEntry, version: String?): Boolean {
        val n = version?.removePrefix("v")?.toIntOrNull() ?: return false
        return entry.catalogVersion != null && n != entry.catalogVersion
    }

    fun describe(t: Throwable): String = when {
            // only a newer CavChat helps: said as the models' list says it
            InstallErrors.describe(t).action == InstallErrors.Action.UpdateApp -> InstallErrors.describe(t).text
            t is CavsMeshException -> "${t.message} (${t.code})"
            else -> t.message ?: t::class.simpleName ?: "failed"
        }
    }
}
