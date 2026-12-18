package com.bitlakelab.iagallery.ui.common

import android.view.KeyCharacterMap
import androidx.compose.ui.input.key.KeyEvent

/** Soft keyboards that send keys mark them as soft, or send them from the virtual device. */
actual fun KeyEvent.fromHardwareKeyboard(): Boolean {
    val e = nativeKeyEvent
    return e.flags and android.view.KeyEvent.FLAG_SOFT_KEYBOARD == 0 && e.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD
}

actual val touchFirst: Boolean = true

actual val shortcutUsesMeta: Boolean = false
