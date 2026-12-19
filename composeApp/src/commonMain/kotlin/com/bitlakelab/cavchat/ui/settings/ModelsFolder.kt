package com.bitlakelab.cavchat.ui.settings

/** The models folder this computer's apps share (desktop); null where the app keeps its own. */
internal expect fun sharedModelsFolder(): String?
