package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What runs once when the app starts: launch options, the catalog, then what the source serves. */
class AppStartup(
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
    private val launch: LaunchRequests,
    private val scope: CoroutineScope,
) {
    private var started = false

    fun start(options: LaunchOptions = LaunchOptions()) {
        apply(options)
        if (started) return
        started = true
        scope.launch {
            catalog.load()
            if (options.catalog != null) catalog.refresh() else catalog.refreshServed()
        }
    }

    /** Applies launch options; also called when a running app gets a new intent. */
    fun apply(options: LaunchOptions) {
        launch.set(options)
        if (options.engine != null || options.source != null || options.catalog != null || options.token != null) {
            settings.update { s ->
                s.copy(
                    engineMode = options.engine ?: s.engineMode,
                    sourceUrl = options.source ?: s.sourceUrl,
                    catalogUrl = options.catalog ?: s.catalogUrl,
                    sourceToken = options.token ?: s.sourceToken,
                )
            }
        }
    }
}
