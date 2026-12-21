package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.account.CloudApi
import com.bitlakelab.cavchat.account.CloudAuth
import com.bitlakelab.cavchat.cavcode.remote.KtorRelayTransport
import com.bitlakelab.cavchat.cavcode.remote.RelayClosed
import com.bitlakelab.cavchat.cavcode.remote.relayHttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The relay adapter over a real WebSocket on this machine, with the engine the apps use on the
 * desktop and on Android (OkHttp).
 */
class KtorRelaySocketTest {
    private companion object {
        /** How long a test may take on a busy machine before it is a failure. */
        val WAIT = 90.seconds
    }

    /**
     * Ktor closes a finished session's outgoing channel with a CancellationException. A caller that
     * took it for its own cancellation stopped: the session's actor ended silently and the
     * connection waited for it forever (a relay drop while the LAN connection closed too).
     */
    @Test
    fun aSendAfterTheRelayClosedFailsWithoutLookingLikeACancellation() = runBlocking {
        val relay = ClosingRelay(code = 4408)
        val http = relayHttpClient()
        // each step waits for what the client sees, all of them within one deadline: a loaded
        // machine makes them slow, not wrong
        val deadline = TimeSource.Monotonic.markNow() + WAIT
        try {
            val cloud = CloudApi(http, "http://127.0.0.1:${relay.port}", "test", "0.0.0")
            val socket = KtorRelayTransport(http, cloud) { CloudAuth("token", "ses_1") }.connect("rh_1")
            withTimeout(-deadline.elapsedNow()) { for (m in socket.incoming) Unit }
            assertEquals(4408, socket.closeCode())
            withTimeout(-deadline.elapsedNow()) { relay.clientClosed.await() }
            // until the engine reports the socket closed a send may still be taken and dropped
            val failure = withTimeout(-deadline.elapsedNow()) {
                while (true) {
                    try {
                        socket.send("""{"type":"ping"}""")
                    } catch (e: Throwable) {
                        return@withTimeout e
                    }
                    delay(20)
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }
            assertIs<RelayClosed>(failure, "got $failure")
            assertTrue(isActive)
        } finally {
            http.close()
            relay.close()
        }
    }

    /** A relay that accepts one WebSocket, closes it with [code] and waits for the client's close frame. */
    private class ClosingRelay(private val code: Int) : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val clientClosed = CompletableDeferred<Unit>()

        init {
            thread(isDaemon = true, name = "closing-relay") {
                runCatching {
                    server.accept().use { s ->
                        val input = s.getInputStream()
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { check(it >= 0) }.toChar())
                        val key = Regex("""(?im)^Sec-WebSocket-Key:\s*(\S+)""").find(head)!!.groupValues[1]
                        val accept = Base64.getEncoder().encodeToString(
                            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray()),
                        )
                        val out = s.getOutputStream()
                        out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
                        val reason = "timeout".toByteArray()
                        out.write(byteArrayOf(0x88.toByte(), (2 + reason.size).toByte(), (code shr 8).toByte(), code.toByte()) + reason)
                        out.flush()
                        while (readFrame(input) != CLOSE) Unit
                        clientClosed.complete(Unit)
                    }
                }.onFailure { clientClosed.completeExceptionally(it) }
            }
        }

        /** One masked client frame; its opcode. */
        private fun readFrame(input: InputStream): Int {
            val b0 = input.read().also { check(it >= 0) { "the client went away" } }
            var length = input.read() and 0x7f
            if (length == 126) length = (input.read() shl 8) or input.read()
            check(length < 126 * 1024) { "unexpected frame" }
            input.readNBytes(4 + length)
            return b0 and 0x0f
        }

        override fun close() = server.close()

        companion object {
            const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
            const val CLOSE = 8
        }
    }
}
