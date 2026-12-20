package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.remote.DuplexStream
import com.bitlakelab.cavchat.cavcode.remote.IpAddress
import com.bitlakelab.cavchat.cavcode.remote.LanCandidate
import com.bitlakelab.cavchat.cavcode.remote.StreamConnector
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

/** Two ends of an in-memory byte pipe, like the two ends of a TCP connection. */
object MemoryDuplex {
    fun pair(): Pair<Pipe, Pipe> {
        val ab = ByteChannel()
        val ba = ByteChannel()
        val a = Pipe(input = ba, output = ab, both = listOf(ab, ba))
        val b = Pipe(input = ab, output = ba, both = listOf(ab, ba))
        return a to b
    }

    /** One end; closing either end breaks both directions, as a reset TCP connection does. */
    class Pipe(override val input: ByteReadChannel, override val output: ByteWriteChannel, private val both: List<ByteChannel>) : DuplexStream {
        var closed = false
            private set

        override fun close() {
            closed = true
            both.forEach { it.cancel(null) }
        }
    }
}

/**
 * The local network between the app and a fake host's LAN listener: connections to [address]
 * reach [accept]; [cut] breaks every connection and makes new ones hang until the connect
 * timeout (the computer left the Wi-Fi), [refuse] makes them fail at once.
 */
class FakeLan(private val scope: CoroutineScope, val address: LanCandidate = LanCandidate("192.168.0.62", 50731)) : StreamConnector {
    var accept: (suspend (DuplexStream) -> Unit)? = null
    var reachable = true
    var refuse = false
    val connects = mutableListOf<String>()

    /** The client's end of every connection made, open or closed. */
    val pipes = mutableListOf<MemoryDuplex.Pipe>()
    private val live = mutableListOf<MemoryDuplex.Pipe>()

    override suspend fun connect(address: IpAddress, port: Int): DuplexStream {
        connects += "${address.text}:$port"
        if (refuse) error("connection refused")
        if (!reachable || address != IpAddress.parse(this.address.host) || port != this.address.port) awaitCancellation()
        val (client, server) = MemoryDuplex.pair()
        live += client
        pipes += client
        val handler = accept ?: error("nothing listens")
        scope.launch { handler(server) }
        return client
    }

    fun cut() {
        reachable = false
        live.forEach { it.close() }
        live.clear()
    }

    fun restore() {
        reachable = true
    }
}
