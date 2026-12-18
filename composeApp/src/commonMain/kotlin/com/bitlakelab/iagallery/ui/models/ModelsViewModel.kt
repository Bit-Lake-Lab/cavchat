package com.bitlakelab.iagallery.ui.models

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.catalog.parseCatalog
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.models.ModelStatus
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelRow(
    val entry: CatalogEntry,
    val status: ModelStatus,
    val bytes: Long,
    val fitProblem: String?,
    val served: Boolean?,
)

class ModelsViewModel(
    initialTask: String?,
    private val manager: ModelManager,
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
    private val engines: EngineManager,
    val platform: Platform,
) : ViewModel() {
    private val _task = MutableStateFlow(initialTask)
    val task: StateFlow<String?> = _task.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val rows: StateFlow<List<ModelRow>> = combine(catalog.catalog, manager.status, catalog.served, _task) { c, st, served, t ->
        c.models.filter { t == null || it.supports(t) }.map { e ->
            ModelRow(
                entry = e,
                status = st[e.id] ?: ModelStatus.NotInstalled,
                bytes = catalog.servedBytes(e),
                fitProblem = com.bitlakelab.iagallery.catalog.DeviceFit.describe(manager.fit(e))
                    ?.takeIf { manager.fit(e) is com.bitlakelab.iagallery.catalog.DeviceFit.Result.TooLittleRam },
                served = if (served.isEmpty()) null else CatalogRepository.modelName(e.model) in served,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Models the source serves that the catalog does not list: candidates for import. */
    val unlisted: StateFlow<List<RemoteModel>> = combine(catalog.catalog, catalog.served) { c, served ->
        val listed = c.models.map { CatalogRepository.modelName(it.model) }.toSet()
        served.values.filter { it.name !in listed }.sortedBy { it.name }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val engineState = engines.state

    init {
        viewModelScope.launch { manager.refresh(); catalog.refreshServed() }
    }

    fun setTask(t: String?) { _task.value = t }

    fun needsLicense(e: CatalogEntry) = manager.needsLicense(e)
    fun acceptLicense(e: CatalogEntry) = manager.acceptLicense(e)
    fun download(e: CatalogEntry) = manager.download(e)
    fun cancel(e: CatalogEntry) = manager.cancel(e)

    fun delete(e: CatalogEntry) {
        viewModelScope.launch {
            val freed = manager.delete(e)
            _message.value = "Deleted ${e.displayName}" + if (freed > 0) " (${com.bitlakelab.iagallery.catalog.formatBytes(freed)} freed)" else ""
        }
    }

    fun unload(e: CatalogEntry) {
        viewModelScope.launch { manager.unload(e); _message.value = "Unloaded ${e.displayName}" }
    }

    fun refresh() {
        viewModelScope.launch {
            catalog.refresh()
            manager.refresh()
        }
    }

    fun consumeMessage() { _message.value = null }

    /** Adds a model the source serves to this device's catalog, for the given tasks. */
    fun importServed(model: RemoteModel, displayName: String, tasks: List<String>, capabilities: List<String>) {
        val entry = CatalogEntry(
            id = "imported-" + model.name,
            displayName = displayName.ifBlank { model.name },
            description = "Imported from the source (${model.format}).",
            model = model.name + "@" + model.version.ifBlank { "latest" },
            bytes = model.bytes,
            tasks = tasks,
            capabilities = capabilities,
            imported = true,
        )
        addImported(listOf(entry))
    }

    /** Adds the entries of a catalog JSON file (a whole catalog, or one entry). */
    fun importCatalogJson(text: String): Result<Int> = runCatching {
        val entries = runCatching { parseCatalog(text).models }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: listOf(com.bitlakelab.iagallery.catalog.CatalogJson.decodeFromString(CatalogEntry.serializer(), text))
        addImported(entries.map { it.copy(imported = true) })
        entries.size
    }

    private fun addImported(entries: List<CatalogEntry>) {
        settings.update { s ->
            val ids = entries.map { it.id }.toSet()
            s.copy(importedModels = s.importedModels.filter { it.id !in ids } + entries)
        }
        _message.value = "Imported ${entries.joinToString { it.displayName }}"
    }

    fun removeImported(e: CatalogEntry) {
        settings.update { s -> s.copy(importedModels = s.importedModels.filter { it.id != e.id }) }
    }
}
