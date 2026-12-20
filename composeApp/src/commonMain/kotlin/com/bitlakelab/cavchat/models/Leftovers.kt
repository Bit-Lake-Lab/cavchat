package com.bitlakelab.cavchat.models

import com.bitlakelab.cavchat.catalog.Catalog
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavs.mesh.InstalledModel

/**
 * The models on this device that no entry of the catalog names: installed from an earlier catalog
 * (on a phone, catalog v4's Pocket TTS is stored as `pocket-tts-en`, which v5 calls
 * `pocket-tts-100m`) or dropped from it (`qwen4-35b-a3b`). Without an entry the picker would not
 * show them, and their space could not be freed: each becomes an entry, no longer offered, that
 * can only be removed.
 */
object Leftovers {
    /** Catalog v5, the first whose list is the runtime's whole offer. */
    private const val SOURCES_CATALOG = 5

    /**
     * [installed]'s models that no entry of [catalog] names, as the entries the picker shows;
     * [label] is the name the runtime gave a model, when it says.
     *
     * Only against a catalog v5 with models in it: before the runtime's catalog is read, or with
     * the hub's (whose installs keep their entries), nothing is left over.
     */
    fun of(catalog: Catalog, installed: List<InstalledModel>, label: (String) -> String? = { null }): List<CatalogEntry> {
        val offered = catalog.models.filter { !it.leftover }
        if (catalog.version < SOURCES_CATALOG || offered.isEmpty()) return emptyList()
        // what ModelManager matches an install against: the entry's model name, or its id
        val named = offered.flatMap { listOf(it.id, CatalogRepository.modelName(it.model)) }.toSet()
        return installed
            .filter { !it.model.startsWith("files:") }
            .filter { CatalogRepository.modelName(it.model) !in named }
            .distinctBy { CatalogRepository.modelName(it.model) }
            .map { i ->
                val name = CatalogRepository.modelName(i.model)
                CatalogEntry(
                    id = name,
                    displayName = label(i.model)?.takeIf { it.isNotBlank() } ?: name,
                    description = DESCRIPTION,
                    model = i.model,
                    bytes = i.bytesOnDisk,
                    retired = true,
                    leftover = true,
                )
            }
    }

    const val DESCRIPTION = "Installed from an earlier list of models. It is no longer offered: remove it to free its space."
}
