package com.bitlakelab.cavchat.cavcode.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One way to reach the host directly with an offer (cavchat-cloud docs/DIRECT.md §3): the
 * strategy behind each `paths` entry of `path.hello`. [LanPath] now; UDP and local sessions
 * plug in the same way.
 */
interface DirectPath {
    val kind: PathKind

    /** Whether [offer] lists anything this path can try. */
    fun canTry(offer: PathMessage.Offer): Boolean

    /** Connects and authenticates; null when no candidate answered. Cancellable. */
    suspend fun connect(offer: PathMessage.Offer): Handshaken?
}

/**
 * The LAN path (§3.5): TCP to every `lan` candidate at once, [DirectTimings.stagger] apart, each
 * with its own `conn` and keys; the preamble and `path.auth` as frame 0; the first connection
 * whose host answers with its own `path.auth` wins and the others are closed.
 */
class LanPath(
    private val connector: StreamConnector,
    private val timings: DirectTimings = DirectTimings(),
    /** Loopback candidates too: debug builds and tests only (a phone over `adb reverse`, an emulator). */
    private val allowLoopback: Boolean = false,
) : DirectPath {
    override val kind = PathKind.Lan

    override fun canTry(offer: PathMessage.Offer): Boolean = LanCandidates.usable(offer.lan, allowLoopback).isNotEmpty()

    override suspend fun connect(offer: PathMessage.Offer): Handshaken? =
        PathRace.first(LanCandidates.usable(offer.lan, allowLoopback).mapIndexed { i, target -> suspend { delay(i * timings.stagger); attempt(offer, target) } })

    private suspend fun attempt(offer: PathMessage.Offer, target: LanTarget): Handshaken? {
        var stream: DuplexStream? = null
        var handedOver = false
        try {
            val s = withTimeoutOrNull(timings.connectTimeout) { connector.connect(target.address, target.port) } ?: return null
            stream = s
            val conn = PathCrypto.newConn()
            val frames = FrameChannel(s, PathCrypto.keys(offer.secret, offer.offer, conn, PathKind.Lan).clientFrames())
            val answered = withTimeoutOrNull(timings.handshake) {
                frames.write(Tunnel.encode(PathMessage.Auth(PathMessage.ROLE_CLIENT)), prefix = PathCrypto.preamble(PathKind.Lan, offer.offer, conn))
                val answer = frames.read().message
                answer is PathMessage.Auth && answer.role == PathMessage.ROLE_HOST
            } ?: false
            if (!answered) return null
            handedOver = true
            return Handshaken(PathKind.Lan, B64Url.encode(conn), frames, s)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            if (!handedOver) stream?.close()
        }
    }
}

/**
 * A numeric IP address, exactly 4 or 16 bytes, parsed strictly: ASCII digits and hex only, no
 * leading zeros in IPv4 parts, no names, zones or embedded IPv4. The LAN path connects to these
 * bytes, never to a string a resolver could look up.
 */
class IpAddress private constructor(private val value: ByteArray) {
    val isV4: Boolean get() = value.size == 4
    fun bytes(): ByteArray = value.copyOf()

    /** The canonical numeric text (dotted quad, or eight hex groups), for logs and tests. */
    val text: String
        get() = if (isV4) value.joinToString(".") { (it.toInt() and 0xff).toString() }
        else (0 until 8).joinToString(":") { i -> (((value[2 * i].toInt() and 0xff) shl 8) or (value[2 * i + 1].toInt() and 0xff)).toString(16) }

    override fun equals(other: Any?): Boolean = other is IpAddress && other.value.contentEquals(value)
    override fun hashCode(): Int = value.contentHashCode()
    override fun toString(): String = text

    companion object {
        fun parse(s: String): IpAddress? = if (':' in s) v6(s) else v4(s)

        private fun v4(s: String): IpAddress? {
            val parts = s.split('.')
            if (parts.size != 4) return null
            val out = ByteArray(4)
            for ((i, p) in parts.withIndex()) {
                if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
                if (p.length > 1 && p[0] == '0') return null
                val n = p.toInt()
                if (n > 255) return null
                out[i] = n.toByte()
            }
            return IpAddress(out)
        }

        private fun v6(s: String): IpAddress? {
            if (s.isEmpty() || !s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' }) return null
            val halves = s.split("::")
            if (halves.size > 2) return null
            fun groups(part: String): List<Int>? {
                if (part.isEmpty()) return emptyList()
                return part.split(':').map { g -> if (g.isEmpty() || g.length > 4) return null else g.toInt(16) }
            }
            val head = groups(halves[0]) ?: return null
            val tail = if (halves.size == 2) groups(halves[1]) ?: return null else emptyList()
            val all = if (halves.size == 2) {
                if (head.size + tail.size > 7) return null
                head + List(8 - head.size - tail.size) { 0 } + tail
            } else {
                if (head.size != 8) return null
                head
            }
            val out = ByteArray(16)
            all.forEachIndexed { i, g ->
                out[2 * i] = (g shr 8).toByte()
                out[2 * i + 1] = g.toByte()
            }
            return IpAddress(out)
        }
    }
}

/** A `lan` candidate the client will try: its numeric address and port. */
data class LanTarget(val address: IpAddress, val port: Int)

/**
 * Which `lan` candidates the client connects to: the ranges the contract lets a host offer
 * (§3.2) — IPv4 10/8, 172.16/12, 192.168/16, 100.64/10, 169.254/16 and IPv6 fc00::/7 — and,
 * with [allowLoopback] (debug builds and tests only), 127/8 and ::1. Never a name to resolve or
 * a public address. At most 8, duplicates dropped, in the host's order.
 */
object LanCandidates {
    const val MAX = 8

    fun usable(candidates: List<LanCandidate>, allowLoopback: Boolean = false): List<LanTarget> =
        candidates.mapNotNull { c ->
            val address = IpAddress.parse(c.host) ?: return@mapNotNull null
            if (c.port !in 1..65535 || !allowed(address, allowLoopback)) null else LanTarget(address, c.port)
        }.distinct().take(MAX)

    fun allowed(host: String, allowLoopback: Boolean = false): Boolean =
        IpAddress.parse(host)?.let { allowed(it, allowLoopback) } ?: false

    fun allowed(address: IpAddress, allowLoopback: Boolean): Boolean {
        val b = address.bytes().map { it.toInt() and 0xff }
        return if (address.isV4) when {
            b[0] == 10 -> true
            b[0] == 172 && b[1] in 16..31 -> true
            b[0] == 192 && b[1] == 168 -> true
            b[0] == 100 && b[1] in 64..127 -> true // 100.64/10: CGNAT, Tailscale
            b[0] == 169 && b[1] == 254 -> true // link-local
            b[0] == 127 -> allowLoopback
            else -> false
        } else when {
            b[0] and 0xfe == 0xfc -> true // fc00::/7, unique local
            b.subList(0, 15).all { it == 0 } && b[15] == 1 -> allowLoopback // ::1
            else -> false
        }
    }
}
