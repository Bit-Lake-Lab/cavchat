package com.bitlakelab.cavchat.platform

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.darwin.dispatch_get_main_queue

/** Network.framework's path updates: every update after the first is a change. */
class IosNetworkMonitor : NetworkMonitor {
    @OptIn(FlowPreview::class)
    override fun changes(): Flow<Unit> = callbackFlow {
        val monitor = nw_path_monitor_create()
        var first = true
        nw_path_monitor_set_update_handler(monitor) { _ ->
            if (first) first = false else trySend(Unit)
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
        awaitClose { nw_path_monitor_cancel(monitor) }
    }.debounce(1_000)
}
