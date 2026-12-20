package com.bitlakelab.cavchat.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce

/** The default network's changes, from [ConnectivityManager] (needs ACCESS_NETWORK_STATE). */
class AndroidNetworkMonitor(private val context: Context) : NetworkMonitor {
    @OptIn(FlowPreview::class)
    override fun changes(): Flow<Unit> = callbackFlow {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        var last: String? = null
        var first = true
        fun seen(key: String?) {
            if (key == last) return
            last = key
            if (first) first = false else trySend(Unit)
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) =
                seen("$network ${lp.linkAddresses.map { it.address.hostAddress }.sorted()}")

            override fun onLost(network: Network) = seen(null)
        }
        connectivity.registerDefaultNetworkCallback(callback)
        awaitClose { runCatching { connectivity.unregisterNetworkCallback(callback) } }
    }.debounce(1_000)
}
