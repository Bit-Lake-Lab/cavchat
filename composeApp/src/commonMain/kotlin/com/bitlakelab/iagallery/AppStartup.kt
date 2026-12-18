package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.catalog.CatalogRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What runs once when the app starts: the catalog, then what the source serves. */
class AppStartup(private val catalog: CatalogRepository, private val scope: CoroutineScope) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            catalog.load()
            catalog.refreshServed()
        }
    }
}
