package com.bitlakelab.iagallery.platform

/** What the app needs to know about the device it runs on. One implementation per platform. */
interface Platform {
    /** "android", "ios" or "desktop". */
    val os: Os
    /** A human-readable description, e.g. "Android 15 (emulator)". */
    val description: String
    /** Total RAM of the device in bytes, 0 when unknown. */
    val totalRamBytes: Long
    /** Where the app keeps its files: settings, conversations, the runtime's model store. */
    val dataDir: String
    /** Default model source: the CAVS DB server the runtime fetches models from. */
    val defaultSourceUrl: String
    val isEmulator: Boolean
}

enum class Os { Android, Ios, Desktop }
