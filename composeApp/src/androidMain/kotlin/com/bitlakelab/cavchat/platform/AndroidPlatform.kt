package com.bitlakelab.cavchat.platform

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.koin.dsl.module

class AndroidPlatform(private val context: Context) : Platform {
    override val os = Os.Android
    override val isEmulator: Boolean =
        Build.FINGERPRINT.contains("generic") || Build.HARDWARE.contains("ranchu") ||
            Build.HARDWARE.contains("goldfish") || Build.PRODUCT.contains("sdk")
    override val description: String =
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}" +
            if (isEmulator) " · emulator" else ""
    override val totalRamBytes: Long by lazy {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }
    override val dataDir: String = context.filesDir.absolutePath
    // Debug builds: the local hub, on the host's loopback, which the emulator reaches at 10.0.2.2.
    override val defaultSourceUrl: String =
        if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            "http://10.0.2.2:${com.bitlakelab.cavchat.engine.Hub.LOCAL_PORT}"
        } else {
            com.bitlakelab.cavchat.engine.Hub.SOURCE
        }
    override val exportDir: String? get() = context.getExternalFilesDir(null)?.absolutePath

    /** VmHWM of /proc/self/status. */
    override fun peakMemoryBytes(): Long? = runCatching {
        java.io.File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }
            ?.split(Regex("\\s+"))?.getOrNull(1)?.toLong()?.times(1024)
    }.getOrNull()

    override fun exit() {
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}

fun androidModule(context: Context) = module {
    single<Context> { context }
    single<Platform> { AndroidPlatform(context) }
    single<JsEngine> { AndroidJsEngine(context) }
    single<PlatformActions> { AndroidActions(context) }
    single<SystemTts> { AndroidTts(context) }
    single<VideoFrames> { AndroidVideoFrames() }
    single<com.bitlakelab.cavchat.media.AudioPlayer> { com.bitlakelab.cavchat.media.AndroidPlayer(context.cacheDir) }
    single<com.bitlakelab.cavchat.account.AccountPlatform> { com.bitlakelab.cavchat.account.AndroidAccountPlatform(context) }
    single<NetworkMonitor> { AndroidNetworkMonitor(context) }
    single<com.bitlakelab.cavchat.p2p.P2pBackendFactory> { com.bitlakelab.cavchat.p2p.JniBackend.factory }
    // the engine browses for CavCode on this network, under a multicast lock (DIRECT.md §5.3)
    single<com.bitlakelab.cavchat.cavcode.local.LocalBrowser> {
        com.bitlakelab.cavchat.cavcode.local.EngineBrowser(com.bitlakelab.cavchat.p2p.AndroidMulticastGuard(context))
    }
}
