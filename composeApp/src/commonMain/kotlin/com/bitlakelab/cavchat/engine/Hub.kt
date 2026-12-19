package com.bitlakelab.cavchat.engine

/** The model hub (cavchat-cloud docs/MODELS.md §2). */
object Hub {
    /** Where release builds take models and the catalog from. */
    const val SOURCE = "https://cavchat-models.bitlakelab.com"

    /** The unified catalog's key among the hub's files. */
    const val CATALOG_KEY = "cavchat/catalog.json"

    /** Debug builds use a hub on this computer, on cavsdb serve's port. */
    const val LOCAL_PORT = 8787
}
