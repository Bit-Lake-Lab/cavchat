package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.p2p.EngineStream
import com.bitlakelab.cavchat.p2p.P2pEngine
import com.bitlakelab.cavchat.p2p.P2pException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The iroh path (cavchat-cloud docs/DIRECT.md §4): QUIC between the two devices' keys through the
 * p2p engine, hole-punched on the network or across the internet.
 *
 * - `path.hello` lists it, with this device's endpoint id, only when the relay has the `iroh`
 *   feature and the engine starts (with the relay's `iroh_relays`).
 * - On an offer with `iroh`, the engine dials the host's endpoint with the offer's hints; the
 *   client writes the preamble `CVP1 || 0x03 || offer || conn` and frame 0 at once, with the keys
 *   of `kind = "iroh"`, and the host's `path.auth` must come back within the handshake time.
 * - Traffic moves only to a direct path (§4.3 step 3): after `path.auth` the connection must
 *   become direct within [DirectTimings.directWait] or it is closed; later, a route through an
 *   iroh relay for that long sends the session back to the relay ([TunnelSession]).
 */
class IrohPath(
    private val engine: P2pEngine,
    private val timings: DirectTimings = DirectTimings(),
) : DirectPath {
    override val kind = PathKind.Iroh

    override suspend fun hello(relay: RelayFeatures): PathHello? {
        if (RelayFeatures.IROH !in relay.features) return null
        val id = engine.startWithRelays(relay.irohRelays) ?: return null
        return PathHello(PathKind.Iroh, id)
    }

    override fun canTry(offer: PathMessage.Offer): Boolean = engine.isRunning && offer.iroh?.let(::usable) == true

    override suspend fun connect(offer: PathMessage.Offer): Handshaken? {
        val iroh = offer.iroh?.takeIf(::usable) ?: return null
        val conn = PathCrypto.newConn()
        val keys = PathCrypto.keys(offer.secret, offer.offer, conn, PathKind.Iroh).clientFrames()
        val preamble = PathCrypto.preamble(PathKind.Iroh, offer.offer, conn)
        val auth = Tunnel.encode(PathMessage.Auth(PathMessage.ROLE_CLIENT))
        var stream: EngineStream? = null
        var handedOver = false
        try {
            val s = try {
                engine.dialPath(iroh.endpointId, iroh.relayUrl, iroh.directAddrs, timings.irohDial)
            } catch (_: P2pException) {
                return null
            }
            stream = s
            // iroh's TLS proved the dialed key; the stream must also name the endpoint the offer did
            if (s.endpointId != null && s.endpointId != iroh.endpointId) return null
            val duplex = s.asDuplex()
            val frames = FrameChannel(duplex, keys)
            if (withTimeoutOrNull(timings.handshake) { frames.write(auth, prefix = preamble) } == null) return null
            val answered = withTimeoutOrNull(timings.handshake) {
                val answer = frames.read().message
                answer is PathMessage.Auth && answer.role == PathMessage.ROLE_HOST
            } ?: false
            if (!answered) return null
            // only a direct path carries traffic (§4.3 step 3)
            withTimeoutOrNull(timings.directWait) { s.route.first { it.direct } } ?: return null
            handedOver = true
            return Handshaken(PathKind.Iroh, B64Url.encode(conn), frames, duplex, s.route)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            if (!handedOver) stream?.close()
        }
    }

    /** An endpoint id as iroh prints it, and at least one hint to reach it. */
    private fun usable(o: IrohOffer): Boolean =
        ENDPOINT_ID.matches(o.endpointId) && (o.relayUrl != null || o.directAddrs.isNotEmpty())

    companion object {
        private val ENDPOINT_ID = Regex("^[0-9a-f]{64}$")
    }
}

/** An engine stream as the byte stream the frames run on. */
internal fun EngineStream.asDuplex(): DuplexStream = object : DuplexStream {
    override val input = this@asDuplex.input
    override val output = this@asDuplex.output
    override fun close() = this@asDuplex.close()
}
