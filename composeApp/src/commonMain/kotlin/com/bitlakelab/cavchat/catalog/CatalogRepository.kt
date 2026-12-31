package com.bitlakelab.cavchat.catalog

import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.settings.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The catalog the app shows: the copy bundled in the app, replaced by the last one refreshed from
 * the source, plus the models imported on this device. It also remembers what the runtime says
 * the source serves, to mark entries as available and fill in their sizes.
 */
class CatalogRepository(
    private val settings: SettingsRepository,
    platform: Platform,
    private val engines: EngineManager,
    private val http: HttpClient,
    private val bundled: suspend () -> String,
    scope: CoroutineScope,
) {
    sealed interface RefreshState {
        data object Idle : RefreshState
        data object Running : RefreshState
        data class Done(val models: Int, val from: String) : RefreshState
        data class Failed(val message: String) : RefreshState
    }

    private val cachePath = Files.join(platform.dataDir, "catalog.json")
    private val base = MutableStateFlow(Catalog())
    private val _served = MutableStateFlow<Map<String, RemoteModel>>(emptyMap())
    private val _refresh = MutableStateFlow<RefreshState>(RefreshState.Idle)

    /** Names the source serves (from the runtime's catalog), by model name without the version. */
    val served: StateFlow<Map<String, RemoteModel>> = _served.asStateFlow()

    private val _runtimeUpdates = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Catalog ids the runtime says have a newer version than the one installed (the shared
     * runtime's `update_available`, which also covers references that are not versions).
     */
    val runtimeUpdates: StateFlow<Set<String>> = _runtimeUpdates.asStateFlow()

    private val _updateBytes = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** What each of [runtimeUpdates] downloads, as the runtime counts it (`update_bytes`), when it says. */
    val updateBytes: StateFlow<Map<String, Long>> = _updateBytes.asStateFlow()

    /**
     * [id] was just installed (by this app or another): at the catalog's version, so the
     * runtime's earlier `update_available` for it no longer holds.
     */
    fun installedCurrent(id: String) {
        _runtimeUpdates.update { it - id }
        _updateBytes.update { it - id }
        _runtimeReconverts.update { it - id }
    }

    private val _runtimeReconverts = MutableStateFlow<Map<String, Long?>>(emptyMap())

    /**
     * Installed catalog ids the runtime says must be converted again before they load (its
     * `reconvert`: the stored copy is older than the entry's `importer_min`), each with what that
     * downloads on this device (`reconvert_bytes`; `0`: nothing; null: not said).
     */
    val runtimeReconverts: StateFlow<Map<String, Long?>> = _runtimeReconverts.asStateFlow()

    /** [id] was converted again: its stored copy meets the entry's `importer_min` now. */
    fun reconverted(id: String) {
        _runtimeReconverts.update { it - id }
    }

    /**
     * The runtime refused to load [id] until it is converted again (`MESH-E-RECONVERT`), and the
     * copy of its catalog read last did not say so: reads it again for what that downloads. When
     * the runtime still does not say (a catalog from a URL, the runtime offline), it is marked
     * with nothing known of it, so the user is asked.
     */
    suspend fun mustReconvert(id: String) {
        val now = if (settings.settings.value.catalogUrl.isBlank()) {
            try {
                engines.client.hubCatalog()?.let(UnifiedCatalog::reconvertBytesIn)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        if (now != null) _runtimeReconverts.value = now
        if (id !in _runtimeReconverts.value) _runtimeReconverts.update { it + (id to null) }
    }
    val refreshState: StateFlow<RefreshState> = _refresh.asStateFlow()

    private val _catalog = MutableStateFlow(Catalog())

    /** The bundled or refreshed catalog plus the imported models and the [leftOnDevice] ones. */
    val catalog: StateFlow<Catalog> = _catalog.asStateFlow()

    private val leftovers = MutableStateFlow<List<CatalogEntry>>(emptyList())

    /**
     * The models on the device that the catalog does not name ([com.bitlakelab.cavchat.models.Leftovers]),
     * listed after the catalog's own until they are removed.
     */
    fun leftOnDevice(entries: List<CatalogEntry>) {
        if (leftovers.value == entries) return
        leftovers.value = entries
        recompute()
    }

    private val linkedHere = MutableStateFlow<List<CatalogEntry>>(emptyList())

    /** The installed models the runtime says came from a link, whichever app added them. */
    fun linkedOnDevice(entries: List<CatalogEntry>) {
        if (linkedHere.value == entries) return
        linkedHere.value = entries
        recompute()
    }

    /** Lists a model added from a link here, before it is installed. */
    fun addLinked(entry: CatalogEntry) {
        settings.update { s -> s.copy(linkedModels = s.linkedModels.filter { it.id != entry.id } + entry) }
        recompute()
    }

    /** Forgets the models added from a link here that [keep] does not hold: removed, or never installed. */
    fun keepLinked(keep: (String) -> Boolean) {
        if (settings.settings.value.linkedModels.all { keep(it.id) }) return
        settings.update { s -> s.copy(linkedModels = s.linkedModels.filter { keep(it.id) }) }
        recompute()
    }

    init {
        scope.launch { settings.settings.collect { recompute() } }
    }

    private fun recompute() {
        val c = base.value
        val imported = settings.settings.value.importedModels.filter { i -> c.models.none { it.id == i.id } }.map { it.normalized() }
        val named = c.models + imported
        // what the runtime lists of an installed model, with what only the link's check said (its licence)
        val mine = settings.settings.value.linkedModels.associateBy { it.id }
        val linked = linkedHere.value.map { l -> mine[l.id]?.let { l.copy(license = it.license) } ?: l }
        val pending = mine.values.filter { m -> linked.none { it.id == m.id } }
        val listed = named + (linked + pending).filter { l -> named.none { it.id == l.id } }
        _catalog.value = c.copy(models = listed + leftovers.value.filter { l -> listed.none { it.id == l.id } })
    }

    /** Loads the cached catalog, or the bundled one. */
    suspend fun load() {
        val cached = Files.readText(cachePath)?.let { runCatching { parseCatalog(it) }.getOrNull() }
        base.value = cached ?: runCatching { parseCatalog(bundled()) }.getOrElse { Catalog() }
        recompute()
    }

    /**
     * Fetches the catalog: from a catalog URL or file the settings name (launch options, scripts),
     * else from the runtime, which reads the hub's unified catalog, else from the source's URL
     * (a runtime that cannot read it). Offline, the copy the app has stays.
     */
    suspend fun refresh(): RefreshState {
        _refresh.value = RefreshState.Running
        val explicit = settings.settings.value.catalogUrl.isNotBlank()
        val fromRuntime = if (explicit) Result.success(null) else runCatching { engines.client.hubCatalog() }
        val url = if (!explicit && fromRuntime.getOrNull() != null) "the model runtime" else settings.catalogUrl
        val result = runCatching {
            val text = if (!explicit && (fromRuntime.isFailure || fromRuntime.getOrNull() != null)) {
                fromRuntime.getOrThrow()!!
            } else if (url.startsWith("/") || url.startsWith("file:") || WINDOWS_PATH.containsMatchIn(url)) {
                // a catalog file on this machine (desktop, the iOS simulator; C:\… on Windows)
                Files.readText(url.removePrefix("file://").removePrefix("file:")) ?: error("cannot read $url")
            } else {
                val token = settings.settings.value.sourceToken
                val response = http.get(url) {
                    if (token.isNotBlank() && url.startsWith(settings.sourceUrl.trimEnd('/'))) {
                        headers.append(io.ktor.http.HttpHeaders.Authorization, "Bearer $token")
                    }
                }
                check(response.status.isSuccess()) { "HTTP ${response.status.value} from $url" }
                response.bodyAsText()
            }
            val parsed = parseCatalog(text)
            check(parsed.models.isNotEmpty()) { "the catalog from $url lists no models" }
            val updates = if (url == "the model runtime") UnifiedCatalog.updateBytesIn(text) else emptyMap()
            _runtimeUpdates.value = updates.keys
            _updateBytes.value = updates.mapNotNull { (id, bytes) -> bytes?.let { id to it } }.toMap()
            _runtimeReconverts.value = if (url == "the model runtime") UnifiedCatalog.reconvertBytesIn(text) else emptyMap()
            Files.writeText(cachePath, text)
            base.value = parsed
            recompute()
            parsed
        }
        refreshServed()
        val state = result.fold(
            onSuccess = { RefreshState.Done(it.models.size, url) },
            onFailure = { RefreshState.Failed(it.message ?: it::class.simpleName ?: "refresh failed") },
        )
        _refresh.value = state
        return state
    }

    /** Asks the runtime which models the source serves. Silent on failure (offline, demo). */
    suspend fun refreshServed() {
        runCatching { engines.client.catalog() }.onSuccess { list ->
            _served.value = list.associateBy { it.name }
        }
    }

    /** Forgets the refreshed copy and goes back to the bundled catalog. */
    suspend fun resetToBundled() {
        Files.delete(cachePath)
        load()
    }

    fun entry(id: String): CatalogEntry? = catalog.value.models.firstOrNull { it.id == id }

    fun forTask(task: String): List<CatalogEntry> = catalog.value.models.filter { it.supports(task) }

    fun servedBytes(entry: CatalogEntry): Long =
        entry.bytes.takeIf { it > 0 } ?: (served.value[modelName(entry.model)]?.bytes ?: 0L)

    companion object {
        /** A unified catalog with no models: what the app shows before it has fetched one. */
        const val EMPTY = """{"version":4,"models":[]}"""

        /** A Windows path, "C:\…" or "C:/…": a file, not a URL with a scheme. */
        private val WINDOWS_PATH = Regex("""^[A-Za-z]:[\\/]""")

        /**
         * The model a reference names, with its representation: "gemma-4-e4b-it@latest" ->
         * "gemma-4-e4b-it", and "embeddinggemma-2@v1#hf" (as the runtime lists it) or
         * "embeddinggemma-2#hf" (as a catalog asks for it) -> "embeddinggemma-2#hf".
         */
        fun modelName(ref: String): String {
            val representation = ref.substringAfter('#', "")
            val name = ref.substringBefore('#').substringBefore('@')
            return if (representation.isEmpty()) name else "$name#$representation"
        }
    }
}
