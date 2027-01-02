package com.bitlakelab.cavchat.models

import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.catalog.FirstPick
import com.bitlakelab.cavchat.settings.ModelConfig
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/**
 * The model a feature screen works with: which ones it may pick (by task), the one picked, and
 * whether it is ready (downloaded and loaded). Feature view models own one.
 *
 * Where making a model ready loads it into memory ([ModelManager.ensureLoads], on phones), an
 * installed model waits as [Readiness.Idle] until something uses it: opening the app costs no
 * memory, and a load the user stopped ([cancel]) does not start again by itself.
 */
class ModelHost(
    private val tasks: List<String>,
    initialModelId: String?,
    private val manager: ModelManager,
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    /** Which catalog entries serve the feature; by default those listed for one of [tasks]. */
    private val match: (CatalogEntry) -> Boolean = { e -> tasks.any { e.supports(it) } },
    /** The product whose `recommended` tiers pick a model when none is installed. */
    private val product: String = com.bitlakelab.cavchat.catalog.Product.CHAT,
) {
    sealed interface Readiness {
        data object NoModel : Readiness
        data object NeedsDownload : Readiness
        /**
         * Installed, but its copy has to be converted again before it loads, and that downloads its
         * files again: the user starts it ([ModelManager.reconvert]).
         */
        data object NeedsReconvert : Readiness
        /** Installed but not in memory: it loads once it is used ([load]), never by itself. */
        data object Idle : Readiness
        data class Preparing(val phase: String, val done: Long, val total: Long) : Readiness
        /** [initMs]: download (when needed) and load, as the app saw it; [loadMs]: the load alone, from the runtime. */
        data class Ready(val initMs: Long, val engine: String, val device: String = "", val loadMs: Long = 0) : Readiness
        data class Failed(val message: String) : Readiness
    }

    val models: StateFlow<List<CatalogEntry>> = catalog.catalog
        .map { c -> c.models.filter(match) }
        .stateIn(scope, SharingStarted.Eagerly, catalog.catalog.value.models.filter(match))

    /**
     * The user's pick; else the model the route named, once the catalog lists it; else [autoId];
     * else an installed model; else, with none installed, the catalog's recommendation for the
     * device ([FirstPick]).
     */
    private val selectedId = MutableStateFlow<String?>(null)
    private val requestedId = initialModelId
    /** A model picked for the user (the first installed one), kept while it is made ready. */
    private val autoId = MutableStateFlow<String?>(null)

    val selected: StateFlow<CatalogEntry?> = combine(models, combine(selectedId, autoId, ::Pair), manager.status) { list, (id, auto), status ->
        list.firstOrNull { it.id == id }
            ?: list.firstOrNull { it.id == requestedId }
            ?: list.firstOrNull { it.id == auto }
            ?: list.firstOrNull { status[it.id] is ModelStatus.Installed }
            ?: FirstPick.choose(list, product, manager.deviceRamBytes)
            ?: list.firstOrNull { it.downloadable }
            ?: list.firstOrNull()
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val _readiness = MutableStateFlow<Readiness>(Readiness.NoModel)
    val readiness: StateFlow<Readiness> = _readiness.asStateFlow()

    private var prepareJob: Job? = null
    // keyed by id and model reference: a catalog that renames an entry's model (a new version, a
    // pinned one) makes the host load that one
    private var preparingId: String? = null
    private var preparedId: String? = null
    /** The model asked for ([load], [prepare]), made ready as soon as it is installed. */
    private var wantedId: String? = null
    /** The model whose load the user stopped, by key: only asking for it loads it again. */
    private var declined: String? = null

    /** The installed models this feature may use, in the catalog's order. */
    val installed: List<CatalogEntry> get() = models.value.filter { manager.isInstalled(it.id) }

    private fun key(e: CatalogEntry) = e.id + "|" + e.model

    init {
        scope.launch {
            combine(selected, manager.status, manager.reconverts) { e, s, _ -> e to (e?.let { s[it.id] }) }.collect { (e, s) ->
                // an installed model picked for the user stays picked: while it is made ready its
                // status changes, which must not move the pick to another model and back
                if (e != null && e.id != selectedId.value && e.id != requestedId && autoId.value == null && s is ModelStatus.Installed) autoId.value = e.id
                if (preparingId != null && preparingId != e?.let(::key)) cancelPrepare()
                when {
                    e == null -> _readiness.value = Readiness.NoModel
                    preparingId == key(e) -> Unit // making it ready already
                    s is ModelStatus.Installed && manager.asksToReconvert(e) -> { preparedId = null; _readiness.value = Readiness.NeedsReconvert }
                    s is ModelStatus.Installed && preparedId == key(e) && (s.loaded || !manager.ensureLoads) -> Unit
                    // asked for, or in memory already (just downloaded): ready at no cost
                    s is ModelStatus.Installed && (!manager.ensureLoads || wantedId == e.id || (s.loaded && declined != key(e))) -> prepare(e)
                    s is ModelStatus.Installed -> { preparedId = null; _readiness.value = Readiness.Idle }
                    // what is left of a load the user stopped, which the runtime may still be ending
                    s is ModelStatus.Downloading && declined == key(e) && !manager.installing(e.id) -> _readiness.value = Readiness.Idle
                    s is ModelStatus.Downloading -> {
                        declined = null
                        // a download started elsewhere (the picker, an update): once it ends, the
                        // version it installed is loaded, not the one prepared before
                        preparedId = null
                        _readiness.value = Readiness.Preparing(s.phase, s.done, s.total)
                    }
                    s is ModelStatus.Failed -> _readiness.value = Readiness.Failed(s.message)
                    else -> { preparedId = null; _readiness.value = Readiness.NeedsDownload }
                }
            }
        }
    }

    fun select(id: String) {
        selectedId.value = id
    }

    /** Makes the selected model ready, downloading it when it is not installed; also the retry after a failure. */
    fun prepare() {
        selected.value?.let { ask(it); prepare(it) }
    }

    /**
     * The selected model is about to be used: loads it when it is installed and not in memory
     * yet. One not installed waits for its download, which the user starts.
     */
    fun load() {
        val e = selected.value ?: return
        if (_readiness.value is Readiness.Ready || preparingId == key(e)) return
        ask(e)
        if (manager.isInstalled(e.id) && !manager.asksToReconvert(e)) prepare(e)
    }

    /**
     * [load] for a model being written to: not one whose load the user stopped, or that failed,
     * which only sending, picking it or a retry loads again.
     */
    fun loadAhead() {
        val e = selected.value ?: return
        if (_readiness.value is Readiness.Idle && declined != key(e)) load()
    }

    /** Loads the selected model and waits for it. False when it failed, was stopped or is not installed. */
    suspend fun ready(): Boolean {
        load()
        return readiness.first { it !is Readiness.Preparing } is Readiness.Ready
    }

    /** Stops making the selected model ready, its download included; it stays unloaded until asked for. */
    fun cancel() {
        val e = selected.value ?: return
        wantedId = null
        declined = key(e)
        cancelPrepare()
        manager.cancel(e)
        if (_readiness.value is Readiness.Preparing && manager.isInstalled(e.id)) _readiness.value = Readiness.Idle
    }

    private fun ask(e: CatalogEntry) {
        declined = null
        wantedId = e.id
    }

    private fun cancelPrepare() {
        prepareJob?.cancel()
        prepareJob = null
        preparingId = null
    }

    /** Makes [entry] ready: downloads what is missing and loads it, timing the load. */
    private fun prepare(entry: CatalogEntry) {
        cancelPrepare()
        preparingId = key(entry)
        preparedId = null
        _readiness.value = Readiness.Preparing("resolve", 0, 0)
        lateinit var job: Job
        job = scope.launch {
            val start = TimeSource.Monotonic.markNow()
            try {
                manager.prepare(entry).collect { ev ->
                    when (ev) {
                        is EnsureEvent.Progress -> _readiness.value = Readiness.Preparing(ev.phase, ev.done, ev.total)
                        is EnsureEvent.Ready -> {
                            preparedId = key(entry)
                            wantedId = null
                            _readiness.value = Readiness.Ready(start.elapsedNow().inWholeMilliseconds, ev.engine, ev.device, ev.loadMs)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                wantedId = null
                _readiness.value = Readiness.Failed(ModelManager.describe(t))
            } finally {
                if (prepareJob === job) { prepareJob = null; preparingId = null }
            }
        }
        prepareJob = job
    }

    val config: ModelConfig? get() = selected.value?.let { settings.modelConfig(it) }

    fun setConfig(config: ModelConfig) {
        val e = selected.value ?: return
        settings.setModelConfig(e.id, config)
    }
}
