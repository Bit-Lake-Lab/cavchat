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
) : DirectPath {
    override val kind = PathKind.Lan

    override fun canTry(offer: PathMessage.Offer): Boolean = LanCandidates.usable(offer.lan).isNotEmpty()

    override suspend fun connect(offer: PathMessage.Offer): Handshaken? =
        PathRace.first(LanCandidates.usable(offer.lan).mapIndexed { i, target -> suspend { delay(i * timings.stagger); attempt(offer, target) } })

    private suspend fun attempt(offer: PathMessage.Offer, target: LanCandidate): Handshaken? {
        var stream: DuplexStream? = null
        var handedOver = false
        try {
            val s = withTimeoutOrNull(timings.connectTimeout) { connector.connect(target.host, target.port) } ?: return null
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
 * Which `lan` candidates the client connects to: addresses the host may offer (§3.2) and its
 * listener accepts (§1.5) — IPv4 private, CGNAT, link-local or loopback, IPv6 ULA or loopback —
 * never a name to resolve or a public address. At most 8, duplicates dropped, in the host's order.
 */
object LanCandidates {
    const val MAX = 8

    fun usable(candidates: List<LanCandidate>): List<LanCandidate> =
        candidates.filter { it.port in 1..65535 && allowed(it.host) }.distinct().take(MAX)

    fun allowed(host: String): Boolean = ipv4(host)?.let(::privateV4) ?: ipv6Allowed(host)

    private fun ipv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        return IntArray(4) { i ->
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all(Char::isDigit)) return null
            p.toInt().takeIf { it in 0..255 } ?: return null
        }
    }

    private fun privateV4(a: IntArray): Boolean = when {
        a[0] == 10 -> true
        a[0] == 172 && a[1] in 16..31 -> true
        a[0] == 192 && a[1] == 168 -> true
        a[0] == 100 && a[1] in 64..127 -> true // CGNAT, Tailscale
        a[0] == 169 && a[1] == 254 -> true // link-local
        a[0] == 127 -> true // the same computer
        else -> false
    }

    private fun ipv6Allowed(host: String): Boolean {
        if (':' !in host || !host.all { it.isLetterOrDigit() || it == ':' }) return false
        val h = host.lowercase()
        if (h == "::1") return true
        val first = h.substringBefore(':')
        if (first.length != 4 || !first.all { it in '0'..'9' || it in 'a'..'f' }) return false
        return first.startsWith("fc") || first.startsWith("fd") // ULA, fc00::/7
    }
}
