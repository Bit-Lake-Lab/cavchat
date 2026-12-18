package com.bitlakelab.iagallery.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.settings.AppSettings
import com.bitlakelab.iagallery.settings.SettingsRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val repo: SettingsRepository,
    private val catalog: CatalogRepository,
    engines: EngineManager,
    val platform: Platform,
    val voice: com.bitlakelab.iagallery.feature.voice.VoiceService,
    private val manager: com.bitlakelab.iagallery.models.ModelManager,
) : ViewModel() {
    val modelStatus = manager.status

    /** What the platform's dictation is: Android's recognizer, iOS's Speech framework, none on desktop. */
    val systemDictationLabel: String get() = when (platform.os) {
        com.bitlakelab.iagallery.platform.Os.Desktop -> "System (none here: uses a model)"
        else -> "System"
    }

    fun needsLicense(e: com.bitlakelab.iagallery.catalog.CatalogEntry) = manager.needsLicense(e)

    /** Downloads [e], accepting its licence: the button says so. */
    fun download(e: com.bitlakelab.iagallery.catalog.CatalogEntry) {
        if (manager.needsLicense(e)) manager.acceptLicense(e)
        manager.download(e)
    }

    val settings: StateFlow<AppSettings> = repo.settings
    val engine: StateFlow<EngineManager.State> = engines.state
    val refresh: StateFlow<CatalogRepository.RefreshState> = catalog.refreshState
    val defaultSource: String get() = platform.defaultSourceUrl
    val effectiveCatalogUrl: String get() = repo.catalogUrl

    fun update(change: (AppSettings) -> AppSettings) = repo.update(change)

    fun refreshCatalog() {
        viewModelScope.launch { catalog.refresh() }
    }

    fun resetCatalog() {
        viewModelScope.launch { catalog.resetToBundled() }
    }
}
