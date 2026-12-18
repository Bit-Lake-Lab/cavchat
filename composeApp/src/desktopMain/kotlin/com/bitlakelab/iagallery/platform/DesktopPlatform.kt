package com.bitlakelab.iagallery.platform

import org.koin.dsl.module
import java.io.File
import java.lang.management.ManagementFactory

class DesktopPlatform : Platform {
    override val os = Os.Desktop
    override val isEmulator = false
    private val osName = System.getProperty("os.name") ?: "unknown"
    override val description: String = "$osName ${System.getProperty("os.version")} · ${System.getProperty("os.arch")}"
    override val totalRamBytes: Long =
        (ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize ?: 0L
    override val dataDir: String = (System.getenv("IAG_DATA_DIR") ?: System.getProperty("iag.dataDir") ?: defaultDir()).also {
        File(it).mkdirs()
    }
    override val defaultSourceUrl = "http://127.0.0.1:8787"

    private fun defaultDir(): String {
        val home = System.getProperty("user.home")
        return when {
            osName.startsWith("Mac") -> "$home/Library/Application Support/IA Gallery"
            osName.startsWith("Windows") -> (System.getenv("APPDATA") ?: home) + "\\IA Gallery"
            else -> "$home/.local/share/iagallery"
        }
    }
}

val desktopModule = module {
    single<Platform> { DesktopPlatform() }
    single<JsEngine> { NoJsEngine }
    single<PlatformActions> { DesktopActions() }
}
