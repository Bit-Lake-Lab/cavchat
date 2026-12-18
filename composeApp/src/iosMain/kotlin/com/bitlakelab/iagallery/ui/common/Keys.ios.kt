package com.bitlakelab.iagallery.ui.common

import androidx.compose.ui.input.key.KeyEvent

/** The soft keyboard types text; key events come from a hardware keyboard (iPad, a paired one). */
actual fun KeyEvent.fromHardwareKeyboard(): Boolean = true

actual val touchFirst: Boolean = true

actual val shortcutUsesMeta: Boolean = true
