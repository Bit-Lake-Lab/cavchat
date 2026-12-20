package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What runs once when the app starts: launch options, the catalog, then what the source serves.
 *
 * The catalog is reached when first needed: it opens the engine, which must find the launch
 * options' source already in the settings (opened with the old ones and then the new,
 * the runtime was open twice on its data directory).
 */
class AppStartup(
    catalog: () -> CatalogRepository,
    private val settings: SettingsRepository,
    private val launch: LaunchRequests,
    private val scope: CoroutineScope,
    /** Runs once the catalog has been refreshed at start (desktop: moving the previous version's models). */
    private val afterCatalog: suspend () -> Unit = {},
) {
    private val catalog by lazy(catalog)
    private var started = false

    fun start(options: LaunchOptions = LaunchOptions()) {
        if (started) {
            apply(options)
            return
        }
        started = true
        if (options.catalog != null) launch.catalogLoading(true)
        apply(options, refresh = false)
        scope.launch {
            try {
                catalog.load()
                // the cached catalog shows at once; the configured one replaces it when it can be
                // fetched, so models the source has just made ready appear (offline, the cache stays)
                catalog.refresh()
            } finally {
                launch.catalogLoading(false)
            }
            runCatching { afterCatalog() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        }
    }

    /** Applies launch options; also called when a running app gets a new intent. */
    fun apply(options: LaunchOptions, refresh: Boolean = true) {
        launch.set(options)
        if (options.source != null || options.catalog != null || options.token != null || options.modelsCatalog != null) {
            settings.update { s ->
                s.copy(
                    sourceUrl = options.source ?: s.sourceUrl,
                    catalogUrl = options.catalog ?: s.catalogUrl,
                    sourceToken = options.token ?: s.sourceToken,
                    modelsCatalog = options.modelsCatalog ?: s.modelsCatalog,
                )
            }
        }
        if (refresh && started && options.catalog != null) {
            launch.catalogLoading(true)
            scope.launch {
                try { catalog.refresh() } finally { launch.catalogLoading(false) }
            }
        }
    }
}
