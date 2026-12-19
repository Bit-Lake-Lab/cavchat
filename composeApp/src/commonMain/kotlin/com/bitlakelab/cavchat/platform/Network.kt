package com.bitlakelab.cavchat.platform

import kotlinx.coroutines.flow.Flow

/**
 * Tells when the device's network changes: another Wi-Fi, Wi-Fi to mobile data, a new address.
 * CavCode remote sessions try a direct connection again then (cavchat-cloud docs/DIRECT.md §3.7).
 */
fun interface NetworkMonitor {
    /** One element per change, after the current network; nothing at subscription. */
    fun changes(): Flow<Unit>
}
