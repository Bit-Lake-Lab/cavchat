package com.bitlakelab.cavchat.platform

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
    override val dataDir: String = DesktopDataDir.resolve().apply { mkdirs() }.path
    override val defaultSourceUrl = "http://127.0.0.1:8787"

    /** VmHWM on Linux; the JVM has no peak figure on macOS or Windows. */
    override fun peakMemoryBytes(): Long? = runCatching {
        File("/proc/self/status").takeIf { it.exists() }?.readLines()?.firstOrNull { it.startsWith("VmHWM:") }
            ?.split(Regex("\\s+"))?.getOrNull(1)?.toLong()?.times(1024)
    }.getOrNull()

    override fun exit() {
        kotlin.system.exitProcess(0)
    }
}

val desktopModule = module {
    single<Platform> { DesktopPlatform() }
    single<JsEngine> { NoJsEngine }
    single<PlatformActions> { DesktopActions() }
    single<SystemTts> { DesktopTts() }
    single<VideoFrames> { DesktopVideoFrames() }
    single<com.bitlakelab.cavchat.media.AudioPlayer> { com.bitlakelab.cavchat.media.DesktopPlayer() }
    single<com.bitlakelab.cavchat.account.AccountPlatform> { com.bitlakelab.cavchat.account.DesktopAccountPlatform(get<Platform>().dataDir) }
}
