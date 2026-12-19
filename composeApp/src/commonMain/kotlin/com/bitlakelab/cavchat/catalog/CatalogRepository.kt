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
    val refreshState: StateFlow<RefreshState> = _refresh.asStateFlow()

    private val _catalog = MutableStateFlow(Catalog())

    /** The bundled or refreshed catalog plus the imported models. */
    val catalog: StateFlow<Catalog> = _catalog.asStateFlow()

    init {
        scope.launch { settings.settings.collect { recompute() } }
    }

    private fun recompute() {
        val c = base.value
        val imported = settings.settings.value.importedModels.filter { i -> c.models.none { it.id == i.id } }.map { it.normalized() }
        _catalog.value = c.copy(models = c.models + imported)
    }

    /** Loads the cached catalog, or the bundled one. */
    suspend fun load() {
        val cached = Files.readText(cachePath)?.let { runCatching { parseCatalog(it) }.getOrNull() }
        base.value = cached ?: runCatching { parseCatalog(bundled()) }.getOrElse { Catalog() }
        recompute()
    }

    /** Fetches the catalog from the configured URL and asks the runtime what the source serves. */
    suspend fun refresh(): RefreshState {
        _refresh.value = RefreshState.Running
        val url = settings.catalogUrl
        val result = runCatching {
            val text = if (url.startsWith("/") || url.startsWith("file:")) {
                // a catalog file on this machine (desktop, the iOS simulator)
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
            check(parsed.models.isNotEmpty()) { "the catalog at $url lists no models" }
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
