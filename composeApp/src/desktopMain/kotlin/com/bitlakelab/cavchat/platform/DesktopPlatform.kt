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
    /** The hub the shared runtime uses (its folder's `config.json`, else the built-in one). */
    override val defaultSourceUrl: String get() =
        com.bitlakelab.cavchat.engine.serve.SharedRuntime.source(com.bitlakelab.cavchat.engine.serve.SharedRuntime.folder())

    /** Made from the computer, so installing the app again keeps its device in the account; random without a machine id. */
    override fun newInstallationId(): String =
        com.bitlakelab.cavchat.account.MachineInstallationId.get() ?: com.bitlakelab.cavchat.account.newInstallationId()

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
    // models: the computer's shared runtime, not one embedded in the app
    single<com.bitlakelab.cavchat.engine.RuntimeOpener> { com.bitlakelab.cavchat.engine.serve.ServeRuntimeOpener(get<Platform>().totalRamBytes) }
    // the previous version's own model store, moved into the shared runtime (MODELS.md §6)
    single {
        val data = get<Platform>().dataDir
        val dir = Files.join(data, "mesh")
        com.bitlakelab.cavchat.models.PreviousStore(
            dir, get(), get(), get(com.bitlakelab.cavchat.di.APP_SCOPE), Files.join(data, "previous-store.json"),
            inUse = { previousStoreOpen(dir) },
        )
    }
    single<JsEngine> { NoJsEngine }
    single<PlatformActions> { DesktopActions() }
    single<SystemTts> { DesktopTts() }
    single<VideoFrames> { DesktopVideoFrames() }
    single<com.bitlakelab.cavchat.media.AudioPlayer> { com.bitlakelab.cavchat.media.DesktopPlayer() }
    single<com.bitlakelab.cavchat.account.AccountPlatform> { com.bitlakelab.cavchat.account.DesktopAccountPlatform(get<Platform>().dataDir) }
    single<NetworkMonitor> { DesktopNetworkMonitor() }
    // the cavchat-p2p sidecar in the app's resources; a copy that can run goes beside the shared runtime
    single<com.bitlakelab.cavchat.p2p.P2pBackendFactory> {
        com.bitlakelab.cavchat.p2p.BundledP2p.factory(spare = { java.io.File(com.bitlakelab.cavchat.engine.serve.SharedRuntime.folder(), "bin") })
    }
    // Tools: the model converter on the cavs-mesh binary the app carries, and the ESP32 tool when
    // the build carries it (its checked copy runs from the app's own data folder)
    single {
        val scope = get<kotlinx.coroutines.CoroutineScope>(com.bitlakelab.cavchat.di.APP_SCOPE)
        val mesh = com.bitlakelab.cavchat.engine.serve.BundledMesh.find()
        val data = get<Platform>().dataDir
        com.bitlakelab.cavchat.tools.ToolsSupport(
            converter = mesh?.let { m ->
                com.bitlakelab.cavchat.tools.converter.ModelConverter(
                    com.bitlakelab.cavchat.tools.converter.DesktopConverter({ m.file }, data), scope,
                )
            },
            esp32 = com.bitlakelab.cavchat.tools.esp32.BundledEsp32.locate()?.let { located ->
                com.bitlakelab.cavchat.tools.esp32.Esp32Wizard(
                    com.bitlakelab.cavchat.tools.esp32.BundledEsp32.bundle(located, spare = { File(data, "bin") }), scope,
                )
            },
        )
    }
}

/** Whether a previous version of the app still running has its model store open (`cache/in-use` names its process). */
internal fun previousStoreOpen(dir: String): Boolean {
    val pid = runCatching { File(dir, "cache/in-use").readText().trim().toLong() }.getOrNull() ?: return false
    if (pid == ProcessHandle.current().pid()) return false
    return ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
}
