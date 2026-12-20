package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.cavcode.MemoryDuplex
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.readInt
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writeInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A local session's stream (DIRECT.md §5.4): `path.info` both ways, u32 framing, keepalive. */
class LocalChannelTest {
    private val client = LocalClientInfo(name = "Pixel 9", platform = "android")
    private val hostInfo = """{"t":"path.info","v":1,"name":"MacBook","project":"/work/app","app_version":"0.2.4","device_id":"dev_1"}"""

    private suspend fun ByteWriteChannel.frame(text: String) {
        val bytes = text.encodeToByteArray()
        writeInt(bytes.size)
        writeByteArray(bytes)
        flush()
    }

    private suspend fun ByteReadChannel.frame(): String = readByteArray(readInt()).decodeToString()

    private fun JsonObject.text(k: String) = (this[k] as JsonPrimitive).content

    /** An open channel and the host's end of its stream, after the `path.info` exchange. */
    private suspend fun TestScope.opened(timings: DirectTimings = DirectTimings()): Triple<LocalChannel, MemoryDuplex.Pipe, MemoryDuplex.Pipe> {
        val (app, host) = MemoryDuplex.pair()
        val hostSide = backgroundScope.async {
            host.output.frame(hostInfo)
            host.input.frame()
        }
        val channel = LocalChannel.open(app, "local:1", client, timings) { testScheduler.currentTime }
        hostSide.await()
        return Triple(channel, app, host)
    }

    @Test
    fun bothSidesSayWhoTheyAreFirst() = runTest {
        val (app, host) = MemoryDuplex.pair()
        val fromClient = backgroundScope.async {
            host.output.frame(hostInfo)
            Tunnel.json.parseToJsonElement(host.input.frame()).jsonObject
        }
        val channel = LocalChannel.open(app, "local:7", client, DirectTimings()) { testScheduler.currentTime }

        assertEquals(LocalHostInfo("MacBook", "/work/app", "0.2.4", "dev_1"), channel.host)
        assertEquals("local:7", channel.id)
        val info = fromClient.await()
        assertEquals("path.info", info.text("t"))
        assertEquals(1, info["v"]!!.jsonPrimitive.content.toInt())
        assertEquals("Pixel 9", info.text("name"))
        assertEquals("android", info.text("platform"))
    }

    @Test
    fun aHostThatStartsWithAnythingElseIsRefused() = runTest {
        val (app, host) = MemoryDuplex.pair()
        backgroundScope.launch {
            host.output.frame(Tunnel.encode(TunnelMessage.Res(1, 200, JsonNull)))
            host.input.frame()
        }
        assertFailsWith<PathProtocolException> {
            LocalChannel.open(app, "local:1", client, DirectTimings()) { testScheduler.currentTime }
        }
        assertTrue(app.closed)
    }

    @Test
    fun aHostThatSaysNothingWithinTheHandshakeIsRefused() = runTest {
        val (app, _) = MemoryDuplex.pair()
        val started = testScheduler.currentTime
        assertFailsWith<PathProtocolException> {
            LocalChannel.open(app, "local:1", client, DirectTimings(handshake = 5_000)) { testScheduler.currentTime }
        }
        assertEquals(5_000, testScheduler.currentTime - started)
        assertTrue(app.closed)
    }

    @Test
    fun messagesAreLengthPrefixedJsonBothWays() = runTest {
        val (channel, _, host) = opened()
        val delivered = mutableListOf<TunnelMessage>()
        val got = CompletableDeferred<Unit>()
        backgroundScope.launch {
            channel.pump(backgroundScope) { m, _ ->
                delivered += m
                if (delivered.size == 2) got.complete(Unit)
            }
        }

        channel.send(Tunnel.encode(TunnelMessage.Sub(3, "/event")))
        val sent = host.input.frame()
        assertEquals(TunnelMessage.Sub(3, "/event"), Tunnel.decode(sent))

        // a ping is answered and not delivered; a pong is dropped
        host.output.frame("""{"t":"path.ping","v":1}""")
        assertEquals("path.pong", Tunnel.json.parseToJsonElement(host.input.frame()).jsonObject.text("t"))
        host.output.frame("""{"t":"path.pong","v":1}""")
        host.output.frame(Tunnel.encode(TunnelMessage.Res(1, 200, JsonNull)))
        host.output.frame(Tunnel.encode(TunnelMessage.Evt(3, JsonPrimitive("x"))))
        got.await()
        assertEquals(listOf(TunnelMessage.Res(1, 200, JsonNull), TunnelMessage.Evt(3, JsonPrimitive("x"))), delivered)
    }

    @Test
    fun anIdleChannelPingsAndASilentOneEnds() = runTest {
        val timings = DirectTimings(pingAfter = 15_000, lossAfter = 45_000)
        val (channel, app, host) = opened(timings)
        val opened = testScheduler.currentTime
        val ended = backgroundScope.async { channel.pump(backgroundScope) { _, _ -> } }

        // nothing sent for 15 s: a ping
        assertEquals("path.ping", Tunnel.json.parseToJsonElement(host.input.frame()).jsonObject.text("t"))
        assertTrue(testScheduler.currentTime - opened >= 15_000)

        // nothing received for 45 s: the channel closes
        ended.await()
        assertTrue(testScheduler.currentTime - opened >= 45_000)
        assertTrue(app.closed)
    }

    @Test
    fun anOversizedMessageEndsTheChannel() = runTest {
        val (channel, app, host) = opened()
        val ended = backgroundScope.async { channel.pump(backgroundScope) { _, _ -> } }
        host.output.writeInt(LocalChannel.MAX_MESSAGE + 1)
        host.output.flush()
        ended.await()
        assertTrue(app.closed)

        // and the app never writes one
        val (other, _, _) = opened()
        assertFailsWith<PathProtocolException> { other.send("x".repeat(LocalChannel.MAX_MESSAGE + 1)) }
    }
}
