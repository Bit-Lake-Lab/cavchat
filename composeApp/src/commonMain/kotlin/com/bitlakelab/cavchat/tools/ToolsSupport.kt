package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.converter.ModelConverter
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard

/**
 * The Tools section, on a computer: the model converter, and the ESP32 board tool when the build
 * carries it. Only the desktop app provides this (USB serial ports and model conversion are
 * computer things); without it the sidebar has no Tools.
 */
class ToolsSupport(
    /** Null when this build has no CAVS Mesh to convert with. */
    val converter: ModelConverter?,
    /** Null when this build carries no ESP32 tool (no `esp32.json` pin). */
    val esp32: Esp32Wizard? = null,
)
