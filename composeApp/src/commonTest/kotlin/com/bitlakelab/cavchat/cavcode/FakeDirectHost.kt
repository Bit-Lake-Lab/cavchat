package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.DuplexStream
import com.bitlakelab.cavchat.cavcode.remote.FrameChannel
import com.bitlakelab.cavchat.cavcode.remote.IrohOffer
import com.bitlakelab.cavchat.cavcode.remote.LanCandidate
import com.bitlakelab.cavchat.cavcode.remote.PathCrypto
import com.bitlakelab.cavchat.cavcode.remote.PathKind
import com.bitlakelab.cavchat.cavcode.remote.PathMessage
import com.bitlakelab.cavchat.cavcode.remote.SecretBytes
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import com.bitlakelab.cavchat.cavcode.remote.constantTimeEquals
import io.ktor.utils.io.readByteArray
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * CavCode's side of `cavcode-path/1` (cavchat-cloud docs/DIRECT.md §3), for tests, in front of a
 * [FakeCavCodeHost]: answers `path.hello` with offers listing [candidates] (or refuses, or stays
 * silent like an older CavCode), accepts LAN and iroh connections handed to [accept] (iroh ones
 * only from the endpoint the client's `path.hello` announced, §4.2), switches both
 * directions, reports and handles losses, keeps sessions detached when the relay drops while on a
 * direct path, and resumes them.
 */
class FakeDirectHost(private val host: FakeCavCodeHost, private val scope: CoroutineScope) {
    sealed interface Mode {
        data object Offer : Mode
        data class Refuse(val reason: String) : Mode

        /** An older CavCode: ignores `path.*`. */
        data object Silent : Mode
    }

    var mode: Mode = Mode.Offer
    var candidates: List<LanCandidate> = listOf(LanCandidate("192.168.0.62", 50731))

    /** The host's iroh part of an offer, given to clients that listed `iroh` (§4.2); null for a LAN-only host. */
    var iroh: IrohOffer? = null

    /** The endpoint ids clients announced in `path.hello`: the only ones the host's engine lets in. */
    val allowedEndpoints = mutableSetOf<String>()

    /** Delay between the host's `path.auth` and its `path.switch` reaching the relay (ordering tests). */
    var relaySwitchDelay: Long = 0
    var answerPings = true

    /** Answers `path.resume` with ok:false whatever the proof. */
    var refuseResume = false

    /**
     * After a planned switch back the host closes the connection this long after its own
     * `path.switch`; a client that closes it first is taken for a loss (`path.lost`, streams end),
     * as the real host does while its switch is still being written.
     */
    var closeAfterSwitchBack: Long = 0

    /** How long the host takes to answer a LAN connection's `path.auth`. */
    var authDelay: Long = 0

    /** Requests that arrive on a direct connection get no answer (to have one in flight at a loss). */
    var swallowDirectRequests = false

    val hellos = mutableListOf<PathMessage.Hello>()
    val lostFromClient = mutableListOf<PathMessage.Lost>()
    val lostToClient = mutableListOf<String>()
    val resumes = mutableListOf<Boolean>()
    val tunnels = mutableListOf<HostTunnel>()

    /** What the host received on each path, by kind (`req`, `sub`, `path.switch` …). */
    val receivedOnRelay = mutableListOf<String>()
    val receivedOnDirect = mutableListOf<String>()

    private val lock = Mutex()
    private class OfferEntry(val tunnel: HostTunnel, val secret: SecretBytes, var used: Boolean)

    private val offers = HashMap<String, OfferEntry>()

    /** A new relay channel to this host; [send] seals one plaintext part and puts it on that channel. */
    fun channel(channelId: String, send: suspend (String) -> Unit): RelayEndpoint = RelayEndpoint(channelId, send)

    inner class RelayEndpoint(private val channelId: String, private val send: suspend (String) -> Unit) {
        private var tunnel: HostTunnel? = null

        suspend fun receive(text: String) {
            val t = tunnel
            if (t != null) return t.fromRelay(text)
            val m = Tunnel.decode(text)
            if (m is PathMessage.Resume && mode != Mode.Silent) {
                val resumed = resume(m)
                resumes += resumed != null
                send(Tunnel.encode(PathMessage.Resumed(resumed != null)))
                if (resumed != null) {
                    resumed.relay = send
                    resumed.relayAlive = true
                    tunnel = resumed
                    return
                }
                tunnel = HostTunnel(send).also { tunnels += it }
                return
            }
            tunnel = HostTunnel(send).also { tunnels += it }
            tunnel!!.fromRelay(text)
        }

        /** The relay socket ended: a tunnel on a direct path stays up, detached (§3.8). */
        suspend fun closed() {
            val t = tunnel ?: return
            t.relayAlive = false
            if (t.link == null) t.channel.closed()
        }

        private suspend fun resume(m: PathMessage.Resume): HostTunnel? {
            if (refuseResume) return null
            val entry = lock.withLock { offers[B64Url.encode(m.offer.bytes())] } ?: return null
            val t = entry.tunnel
            if (t.link == null || t.relayAlive) return null
            val expected = PathCrypto.resumeProof(PathCrypto.resumeKey(entry.secret, m.offer), channelId)
            return t.takeIf { constantTimeEquals(expected, m.proof) }
        }
    }

    /**
     * A connection to the host: a LAN one to its listener (§3.5), or an iroh stream ([from] is
     * then the client's endpoint id, which iroh's TLS proved) whose preamble must say `iroh`.
     * [direct] is the wait for a direct route after `path.auth` (§4.3 step 3): false closes it.
     */
    suspend fun accept(stream: DuplexStream, from: String? = null, direct: suspend () -> Boolean = { true }) {
        val kind = if (from == null) PathKind.Lan else PathKind.Iroh
        val made = withTimeoutOrNull(5_000) {
            if (from != null && from !in allowedEndpoints) return@withTimeoutOrNull null
            val preamble = stream.input.readByteArray(PathCrypto.PREAMBLE_SIZE)
            if (preamble.copyOfRange(0, 4).decodeToString() != "CVP1" || preamble[4] != kind.preambleType) return@withTimeoutOrNull null
            val offer = SecretBytes(preamble.copyOfRange(5, 21))
            val conn = preamble.copyOfRange(21, 37)
            val entry = lock.withLock { offers[B64Url.encode(offer.bytes())] } ?: return@withTimeoutOrNull null
            if (entry.used) return@withTimeoutOrNull null
            val frames = FrameChannel(stream, PathCrypto.keys(entry.secret, offer, conn, kind).hostFrames())
            val auth = frames.read().message
            if (auth !is PathMessage.Auth || auth.role != PathMessage.ROLE_CLIENT) return@withTimeoutOrNull null
            if (lock.withLock { entry.used.also { entry.used = true } }) return@withTimeoutOrNull null
            if (authDelay > 0) delay(authDelay)
            frames.write(Tunnel.encode(PathMessage.Auth(PathMessage.ROLE_HOST)))
            Triple(entry.tunnel, frames, B64Url.encode(conn))
        }
        if (made == null) {
            stream.close()
            return
        }
        val (tunnel, frames, conn) = made
        if (!direct()) {
            stream.close()
            return
        }
        tunnel.switchToDirect(Link(conn, frames, stream, kind))
    }

    class Link(val conn: String, val frames: FrameChannel, val stream: DuplexStream, val kind: PathKind = PathKind.Lan)

    /** One client's tunnel: the paths each direction is on, and the fake host's channel behind it. */
    inner class HostTunnel(var relay: suspend (String) -> Unit) {
        var relayAlive = true
        var link: Link? = null
            private set
        private val out = Mutex()
        private var writingDirect = false
        private var readingDirect: String? = null
        private val held = mutableListOf<Pair<Boolean, String>>()

        val channel = host.HostChannel { part ->
            out.withLock {
                val l = link
                if (writingDirect && l != null) l.frames.write(part) else relay(part)
            }
        }

        suspend fun fromRelay(text: String) {
            receivedOnRelay += kind(text)
            when (val m = Tunnel.decode(text)) {
                is PathMessage.Hello -> if (mode != Mode.Silent) offer(m)
                is PathMessage.Lost -> if (mode != Mode.Silent) {
                    lostFromClient += m
                    if (link?.conn == m.conn) lose(tellClient = false)
                }
                is PathMessage.Switch -> if (readingDirect == null && m.path != PathKind.Relay) {
                    readingDirect = m.conn
                    flush(direct = true)
                }
                else -> if (readingDirect == null) channel.receive(text) else held += false to text
            }
        }

        private suspend fun fromDirect(text: String) {
            receivedOnDirect += kind(text)
            if (readingDirect == null) {
                held += true to text
                return
            }
            val m = Tunnel.decode(text)
            if (m is PathMessage.Switch && m.path == PathKind.Relay) {
                // the client came back to the relay, planned: follow (unless this host started it), then close
                readingDirect = null
                val l = link
                out.withLock {
                    if (writingDirect) l?.let { runCatching { it.frames.write(Tunnel.encode(PathMessage.Switch(PathKind.Relay))) } }
                    writingDirect = false
                }
                flush(direct = false)
                if (l == null) return
                if (closeAfterSwitchBack > 0) {
                    scope.launch {
                        delay(closeAfterSwitchBack)
                        if (link === l) {
                            link = null
                            l.stream.close()
                        }
                    }
                } else {
                    link = null
                    l.stream.close()
                }
                return
            }
            if (swallowDirectRequests && m is com.bitlakelab.cavchat.cavcode.remote.TunnelMessage.Req) return
            channel.receive(text)
        }

        private suspend fun flush(direct: Boolean) {
            val ready = held.filter { it.first == direct }
            held.removeAll(ready)
            for ((d, t) in ready) if (d) fromDirect(t) else channel.receive(t)
        }

        private suspend fun offer(hello: PathMessage.Hello) {
            hellos += hello
            if (PathKind.Iroh in hello.paths) hello.irohEndpointId?.let { allowedEndpoints += it }
            val answer = when (val m = mode) {
                is Mode.Refuse -> PathMessage.Refused(m.reason)
                else -> {
                    val offer = SecretBytes(Random.nextBytes(16))
                    val secret = SecretBytes(Random.nextBytes(32))
                    lock.withLock { offers[B64Url.encode(offer.bytes())] = OfferEntry(this, secret, used = false) }
                    PathMessage.Offer(offer, secret, 60, candidates, iroh?.takeIf { PathKind.Iroh in hello.paths })
                }
            }
            channel.send(answer)
        }

        suspend fun switchToDirect(l: Link) {
            link = l
            out.withLock {
                // from now on the host writes on the direct connection; its path.switch is the
                // relay's last message, possibly delayed on the way (relaySwitchDelay)
                writingDirect = true
                val sw = Tunnel.encode(PathMessage.Switch(l.kind, l.conn))
                if (relaySwitchDelay > 0) scope.launch { delay(relaySwitchDelay); relay(sw) } else relay(sw)
            }
            scope.launch {
                try {
                    while (true) {
                        val frame = l.frames.read()
                        when (frame.message) {
                            PathMessage.Ping -> if (answerPings) out.withLock { l.frames.write(Tunnel.encode(PathMessage.Pong)) }
                            PathMessage.Pong -> Unit
                            else -> frame.message?.let { fromDirect(Tunnel.encode(it)) }
                        }
                    }
                } catch (_: Exception) {
                    if (link === l) lose(tellClient = true)
                }
            }
        }

        /** The direct connection is gone: back to the relay, streams closed without `end` (§3.7). */
        suspend fun lose(tellClient: Boolean) {
            val l = link ?: return
            link = null
            l.stream.close()
            out.withLock { writingDirect = false }
            readingDirect = null
            if (!relayAlive) return
            if (tellClient) {
                lostToClient += l.conn
                relay(Tunnel.encode(PathMessage.Lost(l.conn, "closed")))
            }
            channel.closed()
            flush(direct = false)
            held.clear()
        }

        /** Direct connections turned off on the computer: back to the relay, planned (§3.6). */
        suspend fun switchBack() {
            val l = link ?: return
            out.withLock {
                runCatching { l.frames.write(Tunnel.encode(PathMessage.Switch(PathKind.Relay))) }
                writingDirect = false
            }
        }

        /** Writes [text] on the relay whatever the switch state (a misbehaving host). */
        suspend fun sendOnRelay(text: String) = relay(text)

        /** Breaks the direct connection from the host's side (the computer's network went away). */
        fun dropLink() {
            link?.stream?.close()
        }
    }

    private fun kind(text: String): String = runCatching {
        (Tunnel.json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)["t"].toString().trim('"')
    }.getOrDefault("?")
}
