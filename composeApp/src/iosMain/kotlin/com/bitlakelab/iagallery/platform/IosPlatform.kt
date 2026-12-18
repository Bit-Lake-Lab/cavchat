package com.bitlakelab.iagallery.platform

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
    override val defaultSourceUrl = "http://127.0.0.1:8787"
}

val iosModule = module {
    single<Platform> { IosPlatform() }
    single<JsEngine> { IosJsEngine() }
    single<PlatformActions> { IosActions() }
}
