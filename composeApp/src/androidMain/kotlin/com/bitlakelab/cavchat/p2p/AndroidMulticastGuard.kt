package com.bitlakelab.cavchat.p2p

import android.content.Context
import android.net.wifi.WifiManager
import com.bitlakelab.cavchat.cavcode.local.MulticastGuard

/**
 * Android drops multicast packets unless an app holds a `MulticastLock`: the engine's DNS-SD
 * browsing needs one while it runs (DIRECT.md §5.3). Not reference counted: [acquire] and
 * [release] pair up around one browse.
 */
class AndroidMulticastGuard(context: Context) : MulticastGuard {
    private val lock: WifiManager.MulticastLock? =
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createMulticastLock("cavchat-local-discovery")
            ?.apply { setReferenceCounted(false) }

    override fun acquire() {
        runCatching { lock?.acquire() }
    }

    override fun release() {
        runCatching { if (lock?.isHeld == true) lock.release() }
    }
}
