package com.bitlakelab.cavchat.cavcode.remote

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Which path one direction of a channel is on (cavchat-cloud docs/DIRECT.md §3.6). */
internal sealed interface Leg {
    data object Relay : Leg

    /** The direct connection [conn] (base64url). */
    data class Direct(val conn: String) : Leg
}

/**
 * The receiving side of §3.6: messages are read from one path at a time. A `path.switch` read on
 * the current path moves reading to the path it names; messages that arrive on another path
 * meanwhile wait, in order, up to [limitBytes] (16 MiB), and are delivered once reading reaches
 * that path. Not thread-safe: the session's single actor owns it.
 */
internal class OrderedInbox(private val limitBytes: Long) {
    var reading: Leg = Leg.Relay
        private set

    private class Held(val from: Leg, val message: TunnelMessage, val size: Int)

    private val held = ArrayDeque<Held>()
    private var heldBytes = 0L

    sealed interface Outcome {
        /** Messages to handle now, in order; the `path.switch` messages among them already moved reading. */
        data class Deliver(val messages: List<TunnelMessage>) : Outcome

        /**
         * More than the limit waiting on a path that is not read (either one): the direct
         * connection is dropped as lost, and what waited on the relay is delivered.
         */
        data object Overflow : Outcome
    }

    /** A message that arrived on [from]; [size] counts against the limit while it waits. */
    fun accept(from: Leg, message: TunnelMessage, size: Int): Outcome {
        if (from != reading) {
            held.addLast(Held(from, message, size))
            heldBytes += size
            return if (heldBytes > limitBytes) Outcome.Overflow else Outcome.Deliver(emptyList())
        }
        val out = mutableListOf<TunnelMessage>()
        process(message, out)
        return Outcome.Deliver(out)
    }

    /**
     * Reading moves to [to] without a `path.switch` (after a loss, or when the relay is gone on a
     * direct path): what waits from [to] is delivered, what waits from anywhere else is dropped.
     */
    fun moveTo(to: Leg): List<TunnelMessage> {
        reading = to
        val out = mutableListOf<TunnelMessage>()
        drain(out)
        held.clear()
        heldBytes = 0
        return out
    }

    /** Back to reading the relay (an overflow with no direct connection left): see [moveTo]. */
    fun moveToRelay(): List<TunnelMessage> = moveTo(Leg.Relay)

    private fun process(m: TunnelMessage, out: MutableList<TunnelMessage>) {
        out += m
        if (m !is PathMessage.Switch) return
        val to = if (m.path == PathKind.Relay) Leg.Relay else Leg.Direct(m.conn ?: return)
        if (to == reading) return
        reading = to
        drain(out)
    }

    private fun drain(out: MutableList<TunnelMessage>) {
        while (true) {
            val next = held.firstOrNull { it.from == reading } ?: return
            held.remove(next)
            heldBytes -= next.size
            process(next.message, out)
        }
    }
}

/** Where the relay channel's sealed parts go: one `data` message each. */
internal fun interface RelaySender {
    suspend fun send(part: String)
}

/**
 * The sending side of §3.6: every tunnel message goes, as one unit of fragments, on the path the
 * channel writes to. A switch writes its `path.switch` as the last message on the old path under
 * the same lock, so nothing slips between.
 */
internal class Outbound(private var relay: RelaySender) {
    private val lock = Mutex()
    private var link: DirectLink? = null

    /** Read by the session's actor, which is the only one that changes it. */
    val writing: Leg get() = link?.let { Leg.Direct(it.conn) } ?: Leg.Relay

    suspend fun send(text: String) = lock.withLock {
        val l = link
        for (part in Fragments.split(text)) if (l != null) l.send(part) else relay.send(part)
    }

    /** Writes `path.switch` on the relay as its last message there; everything after goes on [to]. */
    suspend fun toDirect(to: DirectLink) = lock.withLock {
        relay.send(Tunnel.encode(PathMessage.Switch(to.kind, to.conn)))
        link = to
    }

    /**
     * Back to the relay. A planned switch writes `path.switch relay` as the last frame on the
     * direct connection; after a loss, [lost] goes first on the relay (§3.7).
     */
    suspend fun toRelay(planned: Boolean, lost: PathMessage.Lost? = null) = lock.withLock {
        val l = link
        link = null
        if (planned && l != null) runCatching { l.send(Tunnel.encode(PathMessage.Switch(PathKind.Relay))) }
        if (lost != null) relay.send(Tunnel.encode(lost))
    }

    /** A resumed session's new relay channel (§3.8). */
    suspend fun replaceRelay(to: RelaySender) = lock.withLock { relay = to }
}

/**
 * When the client asks the host for an offer (§3.7): when a channel opens; 30 s, 2 min and 10 min
 * after a refusal, a failed attempt or a loss; after that only on a network change or a return to
 * the foreground. A host that never answers `path.hello` does not speak `cavcode-path/1` and is not
 * asked again on that channel.
 */
internal class PathNegotiator(private val retry: List<Long>) {
    var hostSilent: Boolean = false
        private set
    private var failures = 0

    fun onSilent() {
        hostSilent = true
    }

    fun onConnected() {
        failures = 0
    }

    /** After a refusal, a failed attempt or a loss: ms until the next ask, or null to wait for a trigger. */
    fun nextRetry(): Long? = retry.getOrNull(failures).also { if (failures < retry.size) failures++ }

    /** A network change or the foreground: the schedule starts over. */
    fun onTrigger() {
        failures = 0
    }
}
