package com.bitlakelab.cavchat.platform

import kotlinx.cinterop.alloc
import kotlinx.cinterop.ptr
import org.koin.dsl.module
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIDevice

class IosPlatform : Platform {
    override val os = Os.Ios
    override val isEmulator: Boolean = NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null
    override val description: String =
        "${UIDevice.currentDevice.systemName} ${UIDevice.currentDevice.systemVersion} · ${UIDevice.currentDevice.model}" +
            if (isEmulator) " · simulator" else ""
    override val totalRamBytes: Long = NSProcessInfo.processInfo.physicalMemory.toLong()
    // Documents: readable from the host with `xcrun simctl get_app_container <udid> <bundle id> data`.
    override val dataDir: String =
        (NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String)
    // Debug builds: the local hub, on the host's loopback, which the simulator shares.
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    override val defaultSourceUrl: String =
        if (kotlin.native.Platform.isDebugBinary) "http://127.0.0.1:${com.bitlakelab.cavchat.engine.Hub.LOCAL_PORT}"
        else com.bitlakelab.cavchat.engine.Hub.SOURCE

    /** getrusage's ru_maxrss, in bytes on Darwin. */
    @OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
    override fun peakMemoryBytes(): Long? = kotlinx.cinterop.memScoped {
        val usage = alloc<platform.posix.rusage>()
        if (platform.posix.getrusage(platform.posix.RUSAGE_SELF, usage.ptr) == 0) usage.ru_maxrss else null
    }

    override fun exit() {
        platform.posix.exit(0)
    }
}

val iosModule = module {
    single<Platform> { IosPlatform() }
    single<JsEngine> { IosJsEngine() }
    single<PlatformActions> { IosActions() }
    single<SystemTts> { IosTts() }
    single<VideoFrames> { IosVideoFrames() }
    single<com.bitlakelab.cavchat.media.AudioPlayer> { com.bitlakelab.cavchat.media.IosPlayer() }
    single<com.bitlakelab.cavchat.account.AccountPlatform> { com.bitlakelab.cavchat.account.IosAccountPlatform() }
    single<NetworkMonitor> { IosNetworkMonitor() }
    single<com.bitlakelab.cavchat.p2p.P2pBackendFactory> { com.bitlakelab.cavchat.p2p.NativeBackend.factory }
    // iOS browses for CavCode with Network.framework and feeds the engine (DIRECT.md §5.3)
    single<com.bitlakelab.cavchat.cavcode.local.LocalBrowser> {
        com.bitlakelab.cavchat.p2p.BonjourFeedBrowser(get(com.bitlakelab.cavchat.di.APP_SCOPE))
    }
}
