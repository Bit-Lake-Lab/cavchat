package com.bitlakelab.cavchat.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Where the desktop app keeps its data.
 *
 * `CAVCHAT_DATA_DIR` (or `IAG_DATA_DIR`, the name from before the app was called CavChat, or the
 * `cavchat.dataDir` system property) picks a folder; otherwise it is the OS app-data folder:
 * `~/Library/Application Support/CavChat` on macOS, `%APPDATA%\CavChat` on Windows,
 * `~/.local/share/cavchat` elsewhere.
 *
 * The app was called IA Gallery and kept its data in a folder of that name. The first time the
 * new default folder is missing and the old one exists, the old one is renamed in place: the
 * same volume, one atomic rename, nothing copied. If the rename fails, or the old app is running
 * and still writing there, the old folder stays in use and the move is tried again next launch.
 */
internal object DesktopDataDir {
    const val NAME = "CavChat"
    const val LEGACY_NAME = "IA Gallery"

    /** The default folder for this OS, and the one IA Gallery used. */
    data class Defaults(val current: File, val legacy: File)

    fun defaults(osName: String, home: String, appData: String?): Defaults = when {
        osName.startsWith("Mac") -> File(home, "Library/Application Support").let {
            Defaults(File(it, NAME), File(it, LEGACY_NAME))
        }
        osName.startsWith("Windows") -> File(appData ?: home).let { Defaults(File(it, NAME), File(it, LEGACY_NAME)) }
        else -> File(home, ".local/share").let { Defaults(File(it, "cavchat"), File(it, "iagallery")) }
    }

    fun resolve(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
        legacyAppRunning: () -> Boolean = ::legacyAppRunning,
        log: (String) -> Unit = { System.err.println("CavChat: $it") },
    ): File {
        val explicit = env("CAVCHAT_DATA_DIR") ?: env("IAG_DATA_DIR") ?: property("cavchat.dataDir")
        if (!explicit.isNullOrBlank()) return File(explicit)
        val d = defaults(property("os.name") ?: "", property("user.home") ?: ".", env("APPDATA"))
        return migrate(d.current, d.legacy, legacyAppRunning, log)
    }

    /**
     * [current] when it exists or there is nothing to move; [legacy] renamed to [current] when
     * only [legacy] exists; [legacy] itself when it cannot be moved now.
     */
    fun migrate(current: File, legacy: File, legacyAppRunning: () -> Boolean, log: (String) -> Unit): File {
        if (current.exists() || !legacy.isDirectory) return current
        if (legacyAppRunning()) {
            log("IA Gallery is running; using ${legacy.path} until it is closed, then it moves to ${current.path}")
            return legacy
        }
        return try {
            current.parentFile?.mkdirs()
            Files.move(legacy.toPath(), current.toPath(), StandardCopyOption.ATOMIC_MOVE)
            log("moved ${legacy.path} to ${current.path}")
            current
        } catch (e: Exception) {
            log("could not move ${legacy.path} to ${current.path} (${e.javaClass.simpleName}: ${e.message}); using ${legacy.path}")
            legacy
        }
    }

    /** An IA Gallery desktop app (packaged, or run from Gradle) running as this user. */
    private fun legacyAppRunning(): Boolean = runCatching {
        ProcessHandle.allProcesses().anyMatch { p ->
            val cmd = p.info().commandLine().orElse("")
            "com.bitlakelab.iagallery." in cmd || "IA Gallery.app/" in cmd
        }
    }.getOrDefault(false)
}
