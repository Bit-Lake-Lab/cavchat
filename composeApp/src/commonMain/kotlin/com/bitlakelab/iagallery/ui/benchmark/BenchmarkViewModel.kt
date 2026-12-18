package com.bitlakelab.iagallery.ui.benchmark

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkPrompts
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkResult
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkRunner
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkSettings
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkStore
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.platform.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Gallery's Benchmark screen: pick a model, the accelerator, the prompt lengths, the tokens to
 * generate and the runs; run; read prefill and decode speed, time to first token and load time.
 * Launched with `bench-run=1` it starts by itself and, with `bench-exit=1`, closes the app once
 * the result file is written (docs/BENCHMARK.md).
 */
class BenchmarkViewModel(
    initialModelId: String?,
    private val engines: EngineManager,
    private val manager: ModelManager,
    private val catalog: CatalogRepository,
    private val platform: Platform,
    private val store: BenchmarkStore,
    private val launch: LaunchRequests? = null,
    private val readResource: suspend (String) -> ByteArray,
) : ViewModel() {
    data class State(
        val modelId: String? = null,
        val backend: String = "gpu",
        val prefill: String = "128",
        val decode: String = "128",
        val runs: String = "3",
        val warmup: String = "0",
        val reload: Boolean = true,
        val running: Boolean = false,
        val step: String = "",
        val progress: Float = 0f,
        /** The result being made, or the one opened from the list. */
        val shown: BenchmarkResult? = null,
        val history: List<BenchmarkResult> = emptyList(),
        val message: String? = null,
    )

    /** Models that generate text, runnable on this runtime. */
    val models: StateFlow<List<CatalogEntry>> = catalog.catalog
        .map { c -> c.models.filter(::benchmarkable) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, catalog.catalog.value.models.filter(::benchmarkable))

    val status = manager.status

    private val _state = MutableStateFlow(State(modelId = initialModelId))
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    init {
        refreshHistory()
        if (initialModelId == null) {
            viewModelScope.launch {
                val list = models.first { it.isNotEmpty() }
                _state.update { s ->
                    s.copy(modelId = s.modelId ?: (list.firstOrNull { manager.isInstalled(it.id) } ?: list.first()).id)
                }
            }
        }
        launch?.takeBenchmark()?.let { s ->
            _state.update {
                it.copy(
                    modelId = s.model ?: it.modelId, backend = s.backend, prefill = s.prefill.joinToString(", "),
                    decode = s.decode.toString(), runs = s.runs.toString(), warmup = s.warmup.toString(), reload = s.reload,
                )
            }
            viewModelScope.launch {
                launch.catalogReady.first { it }
                start(s, headless = true)
            }
        }
    }

    fun update(f: (State) -> State) = _state.update { f(it).copy(message = null) }

    fun settingsFromForm(): BenchmarkSettings? {
        val s = _state.value
        val prefill = BenchmarkSettings.parseLengths(s.prefill)
        val decode = s.decode.trim().toIntOrNull()
        val runs = s.runs.trim().toIntOrNull()
        val warmup = s.warmup.trim().toIntOrNull()
        if (prefill.isEmpty() || decode == null || decode < 1 || runs == null || runs < 1 || warmup == null || warmup < 0) return null
        return BenchmarkSettings(
            model = s.modelId, backend = s.backend, prefill = prefill, decode = decode, runs = runs,
            warmup = warmup, reload = s.reload,
        )
    }

    fun start() {
        val s = settingsFromForm()
        if (s == null) {
            _state.update { it.copy(message = "Prefill tokens, decode tokens and runs must be numbers.") }
            return
        }
        start(s, headless = false)
    }

    private fun start(settings: BenchmarkSettings, headless: Boolean) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            val id = settings.id ?: BenchmarkResult.newId()
            val entry = models.value.firstOrNull { it.id == settings.model }
                ?: catalog.catalog.value.models.firstOrNull { it.id == settings.model }
            var last: BenchmarkResult? = null
            _state.update { it.copy(running = true, step = "Starting", progress = 0f, shown = null, message = null) }
            try {
                if (entry == null) error("no model ${settings.model ?: ""} in the catalog")
                val installed = runCatching { engines.client.installed() }.getOrElse { emptyList() }
                    .any { CatalogRepository.modelName(it.model) == CatalogRepository.modelName(entry.model) }
                if (!installed) {
                    // a scripted run downloads only when asked to, and accepts a licence only when told
                    val allowed = !headless || launch?.autoDownload == true
                    if (!allowed) error("${entry.displayName} is not downloaded (add iag-download=1)")
                    if (manager.needsLicense(entry)) {
                        if (headless && launch?.acceptLicense == true) manager.acceptLicense(entry)
                        else error("${entry.displayName}'s licence has not been accepted")
                    }
                }
                val prompts = settings.prefill.map { BenchmarkPrompts.load(it, readResource) }
                BenchmarkRunner(engines.client, platform).run(entry, settings.copy(model = entry.id), prompts, id).collect { p ->
                    last = p.result
                    _state.update {
                        it.copy(step = p.step, progress = if (p.total > 0) p.done.toFloat() / p.total else 0f, shown = p.result)
                    }
                    withContext(Dispatchers.Default) { store.save(p.result) }
                }
            } catch (t: Throwable) {
                val failed = last?.let { BenchmarkStore.failed(it, t) } ?: entry?.let {
                    BenchmarkStore.failed(emptyResult(id, it, settings), t)
                }
                if (failed != null) withContext(NonCancellable + Dispatchers.Default) { store.save(failed) }
                _state.update { it.copy(shown = failed ?: it.shown, message = ModelManager.describe(t).takeIf { failed?.status == BenchmarkResult.STATUS_FAILED || failed == null }) }
                if (t is kotlinx.coroutines.CancellationException) throw t
            } finally {
                withContext(NonCancellable) {
                    manager.refresh()
                    _state.update { it.copy(running = false, step = "", progress = 0f) }
                    refreshHistory()
                    if (headless && settings.exit) platform.exit()
                }
            }
        }
    }

    private fun emptyResult(id: String, entry: CatalogEntry, settings: BenchmarkSettings) = BenchmarkResult(
        id = id, status = BenchmarkResult.STATUS_RUNNING, startedAt = kotlin.time.Clock.System.now().toString(),
        app = com.bitlakelab.iagallery.feature.benchmark.AppInfo("com.bitlakelab.iagallery", engines.client.kind, engines.client.runtimeVersion),
        platform = com.bitlakelab.iagallery.feature.benchmark.PlatformInfo(
            platform.os.name.lowercase(), platform.description, platform.isEmulator, platform.totalRamBytes,
        ),
        model = com.bitlakelab.iagallery.feature.benchmark.ModelRecord(entry.id, entry.displayName, entry.model, entry.bytes),
        settings = settings.copy(id = id),
    )

    fun stop() {
        job?.cancel()
    }

    fun open(r: BenchmarkResult) = _state.update { it.copy(shown = r) }

    fun delete(r: BenchmarkResult) {
        store.delete(r.id)
        _state.update { if (it.shown?.id == r.id) it.copy(shown = null) else it }
        refreshHistory()
    }

    fun pathOf(r: BenchmarkResult) = store.pathOf(r.id)

    private fun refreshHistory() {
        viewModelScope.launch(Dispatchers.Default) {
            val list = store.list()
            _state.update { it.copy(history = list) }
        }
    }

    companion object {
        fun benchmarkable(e: CatalogEntry) = e.has("text") && e.runnable && e.tasks.any { it.startsWith("llm_") }
    }
}
