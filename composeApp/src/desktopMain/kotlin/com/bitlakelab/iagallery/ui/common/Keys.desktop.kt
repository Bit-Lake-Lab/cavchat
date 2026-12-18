package com.bitlakelab.iagallery.ui.common

import androidx.compose.ui.input.key.KeyEvent

actual fun KeyEvent.fromHardwareKeyboard(): Boolean = true

actual val touchFirst: Boolean = false

actual val shortcutUsesMeta: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("mac")
