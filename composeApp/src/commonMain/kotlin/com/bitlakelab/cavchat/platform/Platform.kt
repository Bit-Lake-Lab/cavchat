package com.bitlakelab.cavchat.platform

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

    /**
     * A folder other programs can read without the app's rights (Android: the app's external
     * files, readable with `adb shell` on any build); null where [dataDir] is readable already.
     */
    val exportDir: String? get() = null

    /**
     * A new id for this installation (the account's device `installation_id`), made once and kept
     * in the settings: a random UUID; the desktop makes it from the computer instead.
     */
    fun newInstallationId(): String = com.bitlakelab.cavchat.account.newInstallationId()

    /** The process's peak resident memory in bytes, null where the platform does not say. */
    fun peakMemoryBytes(): Long? = null

    /** Ends the app (a scripted benchmark that asked to exit when done). */
    fun exit() {}
}

enum class Os { Android, Ios, Desktop }
