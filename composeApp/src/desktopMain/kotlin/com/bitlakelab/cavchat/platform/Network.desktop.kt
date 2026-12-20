package com.bitlakelab.cavchat.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.net.NetworkInterface

/** The computer's addresses, read every [every] ms: a change in them is a network change. */
class DesktopNetworkMonitor(private val every: Long = 10_000) : NetworkMonitor {
    override fun changes(): Flow<Unit> = flow {
        var last = addresses()
        while (true) {
            delay(every)
            val now = addresses()
            if (now != last) {
                last = now
                emit(Unit)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun addresses(): Set<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { i -> i.inetAddresses.toList().map { "${i.name} ${it.hostAddress}" } }
            .toSet()
    }.getOrDefault(emptySet())
}
