package com.bitlakelab.cavchat.catalog

/**
 * The model picked for someone who has none yet (cavchat-cloud docs/MODELS.md §2): the catalog's
 * `recommended` tiers for a product, `small`, `medium`, `large`; the highest tier that has a model
 * whose `min_ram_gb` fits the device. A tier may have no model (chat has no `large`).
 */
object FirstPick {
    val TIERS = listOf("small", "medium", "large")

    fun choose(entries: List<CatalogEntry>, product: String, deviceRamBytes: Long): CatalogEntry? {
        val ranked = entries.mapNotNull { e ->
            val tier = TIERS.indexOf(e.recommendedFor(product))
            if (tier < 0 || !e.downloadable) null else tier to e
        }
        if (ranked.isEmpty()) return null
        // with the device's memory unknown, the smallest recommended model
        if (deviceRamBytes <= 0) return ranked.minBy { it.first }.second
        return ranked.filter { (_, e) -> DeviceFit.check(e, deviceRamBytes) == DeviceFit.Result.Fits }
            .maxByOrNull { it.first }?.second
    }
}
