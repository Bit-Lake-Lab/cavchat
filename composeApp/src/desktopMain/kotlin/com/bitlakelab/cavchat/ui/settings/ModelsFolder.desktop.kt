package com.bitlakelab.cavchat.ui.settings

internal actual fun sharedModelsFolder(): String? = com.bitlakelab.cavchat.engine.serve.SharedRuntime.folder().path
