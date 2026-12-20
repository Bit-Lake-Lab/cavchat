package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.cavcode.MemoryDuplex
import com.bitlakelab.cavchat.ui.cavcode.pathLabel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.writeInt
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.availableForRead
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The parts of direct connections that need no connection: messages, ordering, schedule, crypto. */
class PathPartsTest {
    private val offer = SecretBytes(ByteArray(16) { it.toByte() })
    private val secret = SecretBytes(ByteArray(32) { (100 + it).toByte() })

    @Test
    fun pathMessagesRoundTripAndHideSecrets() {
        val o = PathMessage.Offer(offer, secret, 60, listOf(LanCandidate("192.168.0.62", 50731)))
        val text = Tunnel.encode(o)
        assertTrue(text.startsWith("""{"t":"path.offer","v":1,"""), text)
        assertEquals(o, Tunnel.decode(text))
        assertFalse(secret.bytes().joinToString().let { it in o.toString() })
        assertEquals("SecretBytes(32 bytes)", secret.toString())

        val messages = listOf(
            PathMessage.Hello(listOf(PathKind.Lan)),
            PathMessage.Refused("busy"),
            PathMessage.Switch(PathKind.Lan, "Y29ubg"),
            PathMessage.Switch(PathKind.Relay),
            PathMessage.Lost("Y29ubg", "silent"),
            PathMessage.Resumed(true),
            PathMessage.Auth("client"),
            PathMessage.Ping,
            PathMessage.Pong,
        )
        for (m in messages) assertEquals(m, Tunnel.decode(Tunnel.encode(m)), Tunnel.encode(m))
        assertEquals("""{"t":"path.hello","v":1,"paths":["lan"]}""", Tunnel.encode(PathMessage.Hello(listOf(PathKind.Lan))))
        assertEquals("""{"t":"path.switch","v":1,"path":"relay"}""", Tunnel.encode(PathMessage.Switch(PathKind.Relay)))
        val resume = PathMessage.Resume(offer, ByteArray(32) { 7 })
        assertEquals(resume, Tunnel.decode(Tunnel.encode(resume)))
    }

    @Test
    fun unknownVersionsKindsAndFieldsAreIgnored() {
        assertNull(Tunnel.decode("""{"t":"path.hello","v":2,"paths":["lan"]}"""))
        assertNull(Tunnel.decode("""{"t":"path.future","v":1}"""))
        assertNull(Tunnel.decode("""{"t":"path.switch","v":1,"path":"carrier-pigeon"}"""))
        // unknown paths in a hello and unknown fields are dropped, the rest is kept
        assertEquals(PathMessage.Hello(listOf(PathKind.Lan)), Tunnel.decode("""{"t":"path.hello","v":1,"paths":["lan","warp"],"x":1}"""))
        // an offer with the phase 2 iroh endpoint
        val withIroh = Tunnel.decode(
            """{"t":"path.offer","v":1,"offer":"AAECAwQFBgcICQoLDA0ODw","secret":"ZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXp7fH1-f4CBgoM","expires_in":60,"lan":[],""" +
                """"iroh":{"endpoint_id":"ab","relay_url":null,"direct_addrs":["192.168.0.62:51820"]}}""",
        )
        assertIs<PathMessage.Offer>(withIroh)
        assertEquals(IrohOffer("ab", null, listOf("192.168.0.62:51820")), withIroh.iroh)
    }

    @Test
    fun theInboxReadsOnePathAtATimeInOrder() {
        val inbox = OrderedInbox(limitBytes = 1_000)
        fun res(id: Int) = TunnelMessage.Res(id, 200, JsonNull)
        val direct = Leg.Direct("c1")
        // direct messages before the relay's path.switch wait
        assertEquals(OrderedInbox.Outcome.Deliver(emptyList()), inbox.accept(direct, res(2), 10))
        assertEquals(OrderedInbox.Outcome.Deliver(listOf(res(1))), inbox.accept(Leg.Relay, res(1), 10))
        val sw = PathMessage.Switch(PathKind.Lan, "c1")
        assertEquals(OrderedInbox.Outcome.Deliver(listOf(sw, res(2))), inbox.accept(Leg.Relay, sw, 10))
        assertEquals(direct, inbox.reading)
        // back to the relay, planned: relay messages wait for the direct path.switch
        assertEquals(OrderedInbox.Outcome.Deliver(emptyList()), inbox.accept(Leg.Relay, res(4), 10))
        assertEquals(OrderedInbox.Outcome.Deliver(listOf(res(3))), inbox.accept(direct, res(3), 10))
        val back = PathMessage.Switch(PathKind.Relay)
        assertEquals(OrderedInbox.Outcome.Deliver(listOf(back, res(4))), inbox.accept(direct, back, 10))
        assertEquals(Leg.Relay, inbox.reading)
    }

    @Test
    fun theInboxOverflowsAndMovesOnALoss() {
        val inbox = OrderedInbox(limitBytes = 100)
        assertEquals(OrderedInbox.Outcome.Deliver(emptyList()), inbox.accept(Leg.Direct("c1"), TunnelMessage.Res(1, 200, JsonNull), 60))
        assertEquals(OrderedInbox.Outcome.Overflow, inbox.accept(Leg.Direct("c1"), TunnelMessage.Res(2, 200, JsonNull), 60))
        // a loss: reading moves to the relay and what waited from the direct path is dropped
        assertEquals(emptyList(), inbox.moveTo(Leg.Relay))
        assertEquals(OrderedInbox.Outcome.Deliver(emptyList()), inbox.accept(Leg.Direct("c1"), TunnelMessage.Res(3, 200, JsonNull), 10))
        assertEquals(listOf<TunnelMessage>(TunnelMessage.Res(3, 200, JsonNull)), inbox.moveTo(Leg.Direct("c1")))
    }

    @Test
    fun askingAgainFollowsTheSchedule() {
        val n = PathNegotiator(listOf(30_000, 120_000, 600_000))
        assertEquals(30_000, n.nextRetry())
        assertEquals(120_000, n.nextRetry())
        assertEquals(600_000, n.nextRetry())
        assertNull(n.nextRetry(), "then only a network change or the foreground")
        assertNull(n.nextRetry())
        n.onTrigger()
        assertEquals(30_000, n.nextRetry())
        n.onConnected()
        assertEquals(30_000, n.nextRetry(), "a loss after a success starts over")
        assertFalse(n.hostSilent)
        n.onSilent()
        assertTrue(n.hostSilent)
    }

    @Test
    fun onlyNumericAddressesInTheContractsRangesAreTried() {
        val ok = listOf(
            "192.168.0.62", "10.0.2.2", "10.255.255.255", "172.16.0.1", "172.31.255.255", "100.64.0.1", "100.127.1.1",
            "169.254.1.1", "fd12:3456::1", "fc00::1", "FD00::ABCD", "fdff:ffff:ffff:ffff:ffff:ffff:ffff:ffff",
        )
        val loopback = listOf("127.0.0.1", "127.1.2.3", "::1", "0:0:0:0:0:0:0:1")
        val no = listOf(
            // public, or outside the ranges
            "8.8.8.8", "172.32.0.1", "172.15.0.1", "100.128.0.1", "100.63.255.255", "192.169.0.1", "169.255.0.1",
            "2001:db8::1", "fe80::1", "fc::1", "fe00::1", "::", "0.0.0.0", "::ffff:192.168.0.1",
            // not a plain numeric address
            "example.com", "192.168.0", "192.168.0.256", "1.2.3.4.5", "", "010.0.0.1", "10.0.0.01", "10.00.0.1",
            "fd00:zz", "fd00::zz", "fdé::1", "fd00::1%en0", "[fd00::1]", "fd00:::1", "fd00::1::2", "1:2:3:4:5:6:7:8:9",
            "fd001::1", "fd00:1:2:3:4:5:6", "\u0661\u0669\u0662.168.0.1", "192.168.0.1 ", " 10.0.0.1", "+10.0.0.1",
        )
        ok.forEach { assertTrue(LanCandidates.allowed(it), it) }
        loopback.forEach {
            assertFalse(LanCandidates.allowed(it), "$it only in development")
            assertTrue(LanCandidates.allowed(it, allowLoopback = true), it)
        }
        no.forEach {
            assertFalse(LanCandidates.allowed(it), it)
            assertFalse(LanCandidates.allowed(it, allowLoopback = true), it)
        }
        // what the client connects to: the address's bytes, deduplicated by value
        val many = (1..12).map { LanCandidate("192.168.0.$it", 5000) } + LanCandidate("192.168.0.1", 5000) + LanCandidate("192.168.0.99", 0)
        assertEquals((1..8).map { LanTarget(IpAddress.parse("192.168.0.$it")!!, 5000) }, LanCandidates.usable(many))
        val same = listOf(LanCandidate("fd00::1", 1), LanCandidate("FD00:0:0:0:0:0:0:1", 1), LanCandidate("fd00:0::0:1", 1))
        assertEquals(1, LanCandidates.usable(same).size)
        assertEquals("fd00:0:0:0:0:0:0:1", LanCandidates.usable(same).single().address.text)
        assertEquals(16, IpAddress.parse("fd00::1")!!.bytes().size)
        assertContentEquals(byteArrayOf(10, 0, 2, 2), IpAddress.parse("10.0.2.2")!!.bytes())
    }

    /** A socket that never answers and keeps what the client wrote after it closes. */
    private class Recorded(private val opened: () -> Unit = {}, private val closedOne: () -> Unit = {}) : DuplexStream {
        val written = ByteChannel()
        private val silent = ByteChannel()
        override val input: ByteReadChannel get() = silent
        override val output: ByteWriteChannel get() = written
        var closed = false
            private set

        init {
            opened()
        }

        override fun close() {
            if (closed) return
            closed = true
            closedOne()
            silent.cancel(null)
        }

        /** The preamble and at least frame 0's length went out before the socket closed. */
        val sentPreamble get() = written.availableForRead >= PREAMBLE + 4

        companion object {
            const val PREAMBLE = 37
        }
    }

    @Test
    fun everySocketThatOpensSendsItsPreambleEvenIfItsAttemptWasCancelled() = runTest {
        // a sibling wins (the race is cancelled) just as this socket opens: the host must still get
        // the preamble and frame 0, or it counts a failure against this device (§1.5)
        for (which in 0..3) {
            val sockets = mutableListOf<Recorded>()
            lateinit var race: Job
            val connector = StreamConnector { _, _ ->
                Recorded().also {
                    sockets += it
                    if (sockets.size == which + 1) race.cancel()
                }
            }
            val lan = (1..4).map { LanCandidate("192.168.0.$it", 5000) }
            race = launch { LanPath(connector).connect(PathMessage.Offer(offer, secret, 60, lan)) }
            race.join()
            assertEquals(which + 1, sockets.size)
            sockets.forEach {
                assertTrue(it.closed, "candidate ${sockets.indexOf(it)} after cancelling at $which")
                assertTrue(it.sentPreamble, "candidate ${sockets.indexOf(it)} after cancelling at $which")
            }
        }
    }

    @Test
    fun atMostFourSocketsAreOpenAtOnceForAnOffer() = runTest {
        var open = 0
        var most = 0
        val sockets = mutableListOf<Recorded>()
        val connector = StreamConnector { _, _ -> Recorded(opened = { open++; most = maxOf(most, open) }, closedOne = { open-- }).also { sockets += it } }
        val lan = (1..8).map { LanCandidate("192.168.0.$it", 5000) }
        // nobody answers: every candidate is tried, never more than four at a time
        assertNull(LanPath(connector).connect(PathMessage.Offer(offer, secret, 60, lan)))
        assertEquals(8, sockets.size)
        assertEquals(LanPath.MAX_OPEN, most)
        assertEquals(0, open)
        assertTrue(sockets.all { it.sentPreamble })
    }

    @Test
    fun loopbackOffersAreTriedOnlyInDevelopment() {
        val offer = PathMessage.Offer(offer, secret, 60, listOf(LanCandidate("127.0.0.1", 8798)))
        val never = StreamConnector { _, _ -> error("not called") }
        assertFalse(LanPath(never).canTry(offer))
        assertTrue(LanPath(never, allowLoopback = true).canTry(offer))
        assertTrue(LanPath(never).canTry(offer.copy(lan = listOf(LanCandidate("192.168.0.62", 8798)))))
    }

    @Test
    fun pathLabels() {
        assertEquals("Through CavChat", pathLabel(ConnectionPath.Relay))
        assertEquals("Direct · this network", pathLabel(ConnectionPath.Direct(PathKind.Lan, Reach.ThisNetwork)))
        assertEquals("Direct · internet", pathLabel(ConnectionPath.Direct(PathKind.Iroh, Reach.Internet)))
    }

    @Test
    fun pathKeysPreambleAndProof() = runTest {
        val conn = ByteArray(16) { (200 + it).toByte() }
        val keys = PathCrypto.keys(secret, offer, conn, PathKind.Lan)
        val other = PathCrypto.keys(secret, offer, conn.copyOf().also { it[0] = 1 }, PathKind.Lan)
        assertFalse(keys.frameC2h.contentEquals(other.frameC2h), "each attempt has its own keys")
        assertFalse(keys.frameC2h.contentEquals(PathCrypto.keys(secret, offer, conn, PathKind.Iroh).frameC2h), "the kind is in the derivation")
        val c = keys.clientFrames()
        val h = keys.hostFrames()
        assertContentEquals("hi".encodeToByteArray(), h.open(c.seal("hi".encodeToByteArray())))
        assertContentEquals("yo".encodeToByteArray(), c.open(h.seal("yo".encodeToByteArray())))

        val pre = PathCrypto.preamble(PathKind.Lan, offer, conn)
        assertEquals(37, pre.size)
        assertEquals("CVP1", pre.copyOfRange(0, 4).decodeToString())
        assertEquals(1, pre[4].toInt())
        assertContentEquals(offer.bytes(), pre.copyOfRange(5, 21))
        assertContentEquals(conn, pre.copyOfRange(21, 37))
        assertEquals(3, PathCrypto.preamble(PathKind.Iroh, offer, conn)[4].toInt())

        val key = PathCrypto.resumeKey(secret, offer)
        val p1 = PathCrypto.resumeProof(key, "ch_1")
        assertEquals(32, p1.size)
        assertFalse(p1.contentEquals(PathCrypto.resumeProof(key, "ch_2")))
        assertTrue(constantTimeEquals(p1, PathCrypto.resumeProof(key, "ch_1")))
        assertFalse(constantTimeEquals(p1, p1.copyOf(31)))
    }

    @Test
    fun framesCheckLengthOrderAndJson() = runTest {
        val keys = PathCrypto.keys(secret, offer, ByteArray(16), PathKind.Lan)
        val (a, b) = MemoryDuplex.pair()
        val client = FrameChannel(a, keys.clientFrames())
        val host = FrameChannel(b, keys.hostFrames())
        backgroundScope.launch {
            client.write(Tunnel.encode(PathMessage.Auth("client")), prefix = PathCrypto.preamble(PathKind.Lan, offer, ByteArray(16)))
            client.write("""{"t":"req","id":1,"method":"GET","path":"/api/info","query":{},"body":null}""")
        }
        assertContentEquals(PathCrypto.preamble(PathKind.Lan, offer, ByteArray(16)), b.input.readByteArray(37))
        assertEquals(PathMessage.Auth("client"), host.read().message)
        assertIs<TunnelMessage.Req>(host.read().message)

        // a length out of range closes
        val (c, d) = MemoryDuplex.pair()
        backgroundScope.launch {
            c.output.writeInt(5)
            c.output.flush()
        }
        assertFailsWith<PathProtocolException> { FrameChannel(d, keys.hostFrames()).read() }

        // a frame sealed with another key (or counter) does not open
        val (e, f) = MemoryDuplex.pair()
        backgroundScope.launch { FrameChannel(e, keys.hostFrames()).write("""{"t":"path.ping","v":1}""") }
        assertFailsWith<PathProtocolException> { FrameChannel(f, keys.hostFrames()).read() }

        // a frame that is not a JSON object
        val (g, i) = MemoryDuplex.pair()
        backgroundScope.launch { FrameChannel(g, keys.clientFrames()).write("[1,2]") }
        assertFailsWith<PathProtocolException> { FrameChannel(i, keys.hostFrames()).read() }
    }
}
