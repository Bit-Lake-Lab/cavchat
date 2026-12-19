package com.bitlakelab.cavchat.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.feature.voice.VoiceService
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.models.PreviousStore
import com.bitlakelab.cavchat.platform.Os
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.settings.AppSettings
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.ui.models.ModelTrait
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Settings: account, appearance, the model new chats start with, skills, voice, storage (the
 * models folder, shared with CavCode on a computer, and the previous version's space) and about.
 */
class SettingsViewModel(
    private val repo: SettingsRepository,
    private val catalog: CatalogRepository,
    engines: EngineManager,
    val platform: Platform,
    val voice: VoiceService,
    private val manager: ModelManager,
    private val skills: SkillRepository,
    /** Desktop: the models the previous version kept in its own folder. */
    private val previous: PreviousStore? = null,
) : ViewModel() {
    val modelStatus = manager.status
    val settings: StateFlow<AppSettings> = repo.settings
    val refresh: StateFlow<CatalogRepository.RefreshState> = catalog.refreshState

    /** The models on this device, chat and speech, with their size. */
    val installed: StateFlow<List<Pair<CatalogEntry, Long>>> = combine(catalog.catalog, manager.status) { c, status ->
        c.models.mapNotNull { e -> (status[e.id] as? ModelStatus.Installed)?.let { e to it.bytesOnDisk } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The chat models on this device: what a new chat can start with. */
    val chatModels: StateFlow<List<CatalogEntry>> = installed.map { list -> list.map { it.first }.filter(ModelTrait::isChat) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** How many skills are on, of how many. */
    val skillCount: StateFlow<Pair<Int, Int>> = combine(skills.skills, skills.disabled) { all, off ->
        all.count { it.name !in off } to all.size
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0 to 0)

    /** Where the models are: on a computer, the folder CavChat and CavCode share. */
    val modelsFolder: String = sharedModelsFolder() ?: engines.meshDir
    val sharedWithCode: Boolean get() = platform.os == Os.Desktop

    val previousState: StateFlow<PreviousStore.State> = previous?.state ?: MutableStateFlow(PreviousStore.State())

    private val _freed = MutableStateFlow<Long?>(null)
    /** Bytes freed from the previous version's folder, once asked. */
    val freed: StateFlow<Long?> = _freed.asStateFlow()

    /** What the platform's dictation is: Android's recognizer, iOS's Speech framework, none on desktop. */
    val systemDictationLabel: String get() = when (platform.os) {
        Os.Desktop -> "System (none here: uses a model)"
        else -> "System"
    }

    init {
        viewModelScope.launch { runCatching { skills.load() } }
        previous?.let { p -> viewModelScope.launch { runCatching { p.scan() } } }
    }

    fun needsLicense(e: CatalogEntry) = manager.needsLicense(e)

    /** Downloads [e], accepting its licence: the button says so. */
    fun download(e: CatalogEntry) {
        if (manager.needsLicense(e)) manager.acceptLicense(e)
        manager.download(e)
    }

    fun update(change: (AppSettings) -> AppSettings) = repo.update(change)

    /** The model new chats start with; blank for the one used last. */
    fun setDefaultModel(id: String) = repo.update { it.copy(defaultModel = id) }

    fun refreshCatalog() {
        viewModelScope.launch { catalog.refresh() }
    }

    /** Deletes the previous version's model folder, on the person's request. */
    fun freePrevious() {
        val p = previous ?: return
        viewModelScope.launch { _freed.value = p.free() }
    }
}
