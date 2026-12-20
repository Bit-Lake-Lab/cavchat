package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.p2p.EngineRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.TimeSource

/**
 * Direct connections for a computer (cavchat-cloud docs/DIRECT.md §3): whether the user allows
 * them, the [paths] to try (strategies, in the order they start), the timings and a monotonic
 * clock in ms (both replaceable in tests).
 */
class DirectConfig(
    val enabled: StateFlow<Boolean>,
    val paths: List<DirectPath>,
    val timings: DirectTimings = DirectTimings(),
    val now: () -> Long = monotonicMillis(),
) {
    companion object {
        /** The relay only. */
        fun off() = DirectConfig(MutableStateFlow(false), emptyList())
    }
}

/** Milliseconds from a fixed point, never going back. */
fun monotonicMillis(): () -> Long {
    val origin = TimeSource.Monotonic.markNow()
    return { origin.elapsedNow().inWholeMilliseconds }
}

/** The path the connected computer's traffic takes now, for the interface (§3.9). */
sealed interface ConnectionPath {
    data object Relay : ConnectionPath
    data class Direct(val kind: PathKind, val reach: Reach) : ConnectionPath

    /** A local session on this network, without the relay (DIRECT.md §5.4). */
    data object Local : ConnectionPath
}

/**
 * One tunnel with the host: requests waiting for answers, the event subscription, and the path
 * each direction is on. It starts on a relay channel and can move its traffic to a direct
 * connection and back (§3.6), survive a lost direct connection (§3.7) and, while on a direct
 * path, the loss of its relay channel until a new one resumes it (§3.8).
 *
 * Everything that changes the path state runs in one actor coroutine fed by [inputs], so the
 * relay reader, the direct reader, timers and settings never race; senders only take the
 * [Outbound] lock.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class TunnelSession(
    private val parent: CoroutineScope,
    relay: TunnelChannel,
    private val direct: DirectConfig,
    private val ids: AtomicInt,
    private val eventTypes: List<String>,
    private val onEvent: suspend (JsonObject) -> Unit,
    private val onPath: (ConnectionPath) -> Unit,
    private val onEnded: (TunnelSession, String) -> Unit,
) {
    private val job = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + job)
    private val inputs = Channel<Input>(INPUT_CAPACITY, onUndeliveredElement = ::discard)
    private val pending = ConcurrentMap<Int, CompletableDeferred<RemoteResponse>>()
    private val outbound = Outbound(relay)
    private val inbox = OrderedInbox(direct.timings.heldLimitBytes)
    private val frags = Fragments.Reassembler()
    private val negotiator = PathNegotiator(direct.timings.retry)
    private val timings get() = direct.timings

    // The actor's state: read elsewhere only where marked.
    @Volatile private var relayChannel: TunnelChannel = relay
    @Volatile private var link: DirectLink? = null
    private var relayUp = true
    private var eventsId = 0
    private var connecting: Job? = null
    private var offerTimer: Job? = null
    private var retryTimer: Job? = null
    private var switchBackTimer: Job? = null
    private var graceTimer: Job? = null

    // An iroh link passing through an iroh relay: back to the relay if it lasts (§4.3 step 3).
    private var routeTimer: Job? = null

    // A connection both sides switched away from, open until the host closes it (read by close()).
    @Volatile private var retiring: DirectLink? = null
    private var retireTimer: Job? = null

    // Connections this client retired, to recognise the host's `path.lost` for one of them.
    private val retired = ArrayDeque<String>()
    private var path: ConnectionPath = ConnectionPath.Relay

    private sealed interface Input {
        data object Open : Input
        class FromRelay(val channel: TunnelChannel, val message: TunnelMessage, val size: Int) : Input
        class FromDirect(val link: DirectLink, val message: TunnelMessage, val size: Int) : Input
        class LinkEnded(val link: DirectLink, val reason: String) : Input
        class Connected(val made: Handshaken, val offer: PathMessage.Offer) : Input
        data object ConnectFailed : Input
        data object Ask : Input
        data object OfferTimeout : Input
        class Enabled(val on: Boolean) : Input
        data object Trigger : Input
        data object Resubscribe : Input
        data object SwitchBackTimeout : Input
        data object GraceOver : Input
        class RetireTimeout(val link: DirectLink) : Input
        class RouteChanged(val link: DirectLink, val route: EngineRoute) : Input
        class RouteTimeout(val link: DirectLink) : Input
        class RelayLost(val reply: CompletableDeferred<Boolean>) : Input
        class ResumeWith(val channel: String, val reply: CompletableDeferred<PathMessage.Resume?>) : Input
        class RelayBack(val channel: TunnelChannel) : Input
    }

    /**
     * Starts the actor; a [fresh] session subscribes to events (written before this returns, so
     * the channel's first message is the subscription) and then asks for a direct path.
     */
    suspend fun start(fresh: Boolean) {
        if (fresh) subscribe()
        scope.launch {
            for (input in inputs) {
                try {
                    handle(input)
                } catch (e: CancellationException) {
                    // only the session's own cancellation ends the actor: any other (one a library
                    // throws for a closed channel) would leave inputs that nobody reads, and whoever
                    // waits on a reply waiting forever
                    currentCoroutineContext().ensureActive()
                } catch (_: Exception) {
                    // one input failing (a socket that just closed) must not stop the session
                }
            }
        }
        scope.launch { direct.enabled.drop(1).collect { post(Input.Enabled(it)) } }
        if (fresh) scope.launch { post(Input.Open) }
    }

    /** Sends a request and waits up to [timeout] ms for its answer. */
    suspend fun request(id: Int, req: TunnelMessage.Req, timeout: Long): RemoteResponse {
        val answer = CompletableDeferred<RemoteResponse>()
        pending[id] = answer
        try {
            if (!job.isActive) throw RemoteUnavailable(LOST, retryable = true)
            try {
                outbound.send(Tunnel.encode(req))
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteUnavailable) {
                throw e
            } catch (_: Exception) {
                throw RemoteUnavailable("Can't reach your computer right now.", retryable = true)
            }
            return withTimeoutOrNull(timeout) { answer.await() }
                ?: throw RemoteUnavailable("Your computer did not answer in time.", retryable = true)
        } finally {
            pending.remove(id)
        }
    }

    /** A tunnel message read on relay channel [channel]. */
    suspend fun fromRelay(channel: TunnelChannel, message: TunnelMessage, size: Int) = post(Input.FromRelay(channel, message, size))

    /**
     * The relay socket closed with a code that keeps direct paths (§3.8): true when this session
     * goes on over its direct connection, detached, until a new channel resumes it or the grace
     * ends; false when it has no direct path (the caller ends it).
     */
    suspend fun relayLost(): Boolean {
        val reply = CompletableDeferred<Boolean>()
        if (!post(Input.RelayLost(reply))) return false
        return reply.await()
    }

    /** The `path.resume` for new channel [channel], or null when the direct connection is gone. */
    suspend fun resumeRequest(channel: String): PathMessage.Resume? {
        val reply = CompletableDeferred<PathMessage.Resume?>()
        if (!post(Input.ResumeWith(channel, reply))) return null
        return reply.await()
    }

    /** The host resumed this session on [channel]: it becomes the session's relay channel. */
    suspend fun relayBack(channel: TunnelChannel) {
        post(Input.RelayBack(channel))
    }

    /** A network change or a return to the foreground: ask for a direct path again (§3.7). */
    fun trigger() {
        scope.launch { post(Input.Trigger) }
    }

    /** Ends the session: the direct connection closes and waiting requests fail with [error]. */
    fun close(error: Exception = RemoteUnavailable(LOST, retryable = true)) {
        job.cancel()
        // inputs still queued are discarded: a connection made meanwhile closes
        inputs.cancel()
        link?.close("closed")
        retiring?.close("closed")
        retiring = null
        link = null
        for (id in pending.keys()) pending.take(id)?.completeExceptionally(error)
    }

    /** False once the session ended; an input that never reaches the actor goes to [discard]. */
    private suspend fun post(input: Input): Boolean = runCatching { inputs.send(input) }.isSuccess

    /** An input the actor will never handle: its connection closes, whoever waits gets an answer. */
    private fun discard(input: Input) {
        when (input) {
            is Input.Connected -> input.made.close()
            is Input.RelayLost -> input.reply.complete(false)
            is Input.ResumeWith -> input.reply.complete(null)
            else -> Unit
        }
    }

    private fun timer(ms: Long, input: Input): Job = scope.launch {
        delay(ms)
        post(input)
    }

    // -----------------------------------------------------------------------------------------
    // The actor
    // -----------------------------------------------------------------------------------------

    private suspend fun handle(input: Input) {
        when (input) {
            Input.Open -> ask()
            is Input.FromRelay -> {
                if (input.channel !== relayChannel) return
                when (val m = input.message) {
                    // written on the relay whatever the switch state: handled at once (§3.7)
                    is PathMessage.Lost -> onPeerLost(m)
                    // answered while the connection resumes, before this session reads the channel
                    is PathMessage.Resumed -> Unit
                    else -> {
                        val outcome = inbox.accept(Leg.Relay, m, input.size)
                        // too much waiting on the relay for the direct path's switch: lose the direct path
                        if (outcome is OrderedInbox.Outcome.Overflow) {
                            val conn = (inbox.reading as? Leg.Direct)?.conn ?: link?.conn
                            if (conn != null) lose(conn, "overflow", tellHost = true) else for (x in inbox.moveToRelay()) dispatch(x)
                        } else {
                            deliver(outcome)
                        }
                    }
                }
            }
            is Input.FromDirect -> {
                val l = input.link
                if (l !== link) return
                val outcome = inbox.accept(Leg.Direct(l.conn), input.message, input.size)
                if (outcome is OrderedInbox.Outcome.Overflow) lose(l.conn, "overflow", tellHost = true) else deliver(outcome)
            }
            is Input.LinkEnded -> when {
                input.link === link -> lose(input.link.conn, input.reason, tellHost = true)
                // the host closed the connection after the switch back, as planned
                input.link === retiring -> endRetiring()
            }
            is Input.RetireTimeout -> if (input.link === retiring) endRetiring()
            is Input.RouteChanged -> if (input.link === link) onRoute(input.route)
            is Input.RouteTimeout -> if (input.link === link) {
                routeTimer = null
                // still through an iroh relay after the wait: back to the relay, planned, and ask
                // again later (once the host followed, onSwitched schedules that)
                if (input.link.route?.direct == false) {
                    switchBack()
                    if (link == null) scheduleRetry()
                }
            }
            is Input.Connected -> onConnected(input.made, input.offer)
            Input.ConnectFailed -> {
                connecting = null
                checkOrphanSwitch()
                scheduleRetry()
            }
            Input.Ask -> {
                retryTimer = null
                ask()
            }
            Input.OfferTimeout -> {
                offerTimer = null
                negotiator.onSilent()
            }
            is Input.Enabled -> if (input.on) {
                negotiator.onTrigger()
                ask()
            } else {
                stopAsking()
                switchBack()
            }
            Input.Trigger -> {
                negotiator.onTrigger()
                ask()
            }
            Input.Resubscribe -> subscribe()
            Input.SwitchBackTimeout -> {
                switchBackTimer = null
                // the host did not follow back to the relay: drop the connection as lost
                val l = link ?: return
                if (inbox.reading != Leg.Relay) lose(l.conn, "switch timeout", tellHost = true)
            }
            Input.GraceOver -> if (!relayUp) end("The direct connection to your computer timed out without the relay.")
            is Input.RelayLost -> input.reply.complete(onRelayLost())
            is Input.ResumeWith -> {
                val l = link
                input.reply.complete(l?.let { PathMessage.Resume(it.offer, PathCrypto.resumeProof(it.resumeKey, input.channel)) })
            }
            is Input.RelayBack -> {
                relayChannel = input.channel
                outbound.replaceRelay(input.channel)
                relayUp = true
                graceTimer?.cancel()
                graceTimer = null
            }
        }
    }

    private suspend fun deliver(outcome: OrderedInbox.Outcome) {
        if (outcome is OrderedInbox.Outcome.Deliver) for (m in outcome.messages) dispatch(m)
    }

    private suspend fun dispatch(m: TunnelMessage) {
        when (m) {
            is TunnelMessage.Res -> {
                pending[m.id]?.complete(RemoteResponse(m.status, m.body))
                // the stream could not be opened: try again in a moment
                if (m.id == eventsId) resubscribeIn(2_000)
            }
            is TunnelMessage.Evt -> if (m.id == eventsId) (m.data as? JsonObject)?.let { onEvent(it) }
            is TunnelMessage.End -> if (m.id == eventsId && m.reason != "unsub") resubscribeIn(1_000)
            is TunnelMessage.Frag -> {
                val whole = runCatching { frags.accept(m) }.getOrElse {
                    frags.reset()
                    null
                } ?: return
                Tunnel.decode(whole)?.let { dispatch(it) }
            }
            is PathMessage.Offer -> onOffer(m)
            is PathMessage.Refused -> {
                offerTimer?.cancel()
                offerTimer = null
                scheduleRetry()
            }
            is PathMessage.Switch -> onSwitched(m)
            else -> Unit
        }
    }

    private suspend fun subscribe() {
        val id = ids.fetchAndAdd(1)
        eventsId = id
        runCatching { outbound.send(Tunnel.encode(TunnelMessage.Sub(id, "/api/event", Tunnel.query("types" to eventTypes)))) }
    }

    private fun resubscribeIn(ms: Long) {
        timer(ms, Input.Resubscribe)
    }

    // -----------------------------------------------------------------------------------------
    // Asking for a direct path, connecting, switching (§3.2, §3.5, §3.6)
    // -----------------------------------------------------------------------------------------

    private suspend fun ask() {
        retryTimer?.cancel()
        retryTimer = null
        if (!direct.enabled.value || !relayUp || link != null || connecting != null || offerTimer != null || negotiator.hostSilent) return
        val relay = RelayFeatures(relayChannel.features, relayChannel.irohRelays)
        val entries = direct.paths.mapNotNull { path -> helloOf(path, relay) }
        val kinds = entries.map { it.kind }.distinct()
        if (kinds.isEmpty()) return
        val hello = PathMessage.Hello(kinds, entries.firstNotNullOfOrNull { it.endpointId })
        runCatching { outbound.send(Tunnel.encode(hello)) }.onFailure { return }
        offerTimer = timer(timings.offerWait, Input.OfferTimeout)
    }

    /** A path's `path.hello` entry; a path that is not ready in time (the engine starting) is left out. */
    private suspend fun helloOf(path: DirectPath, relay: RelayFeatures): PathHello? = try {
        withTimeoutOrNull(timings.pathPrepare) { path.hello(relay) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * An iroh link's route changed (§4.3 step 3): traffic stays on it only while it is direct; a
     * route through an iroh relay that lasts [DirectTimings.directWait] sends it back to the relay.
     * The interface follows its reach (this network or the internet).
     */
    private fun onRoute(route: EngineRoute) {
        if (route.direct) {
            routeTimer?.cancel()
            routeTimer = null
        } else if (routeTimer == null) {
            val l = link ?: return
            routeTimer = timer(timings.directWait, Input.RouteTimeout(l))
        }
        updatePath()
    }

    private fun stopRouteTimer() {
        routeTimer?.cancel()
        routeTimer = null
    }

    private fun stopAsking() {
        offerTimer?.cancel()
        offerTimer = null
        retryTimer?.cancel()
        retryTimer = null
        connecting?.cancel()
        connecting = null
    }

    private fun scheduleRetry() {
        retryTimer?.cancel()
        retryTimer = null
        if (!direct.enabled.value || negotiator.hostSilent) return
        val wait = negotiator.nextRetry() ?: return
        retryTimer = timer(wait, Input.Ask)
    }

    private fun onOffer(offer: PathMessage.Offer) {
        offerTimer?.cancel()
        offerTimer = null
        if (!direct.enabled.value || !relayUp || link != null || connecting != null) return
        val strategies = direct.paths.filter { it.canTry(offer) }
        if (strategies.isEmpty()) {
            scheduleRetry()
            return
        }
        connecting = scope.launch {
            val made = PathRace.first(strategies.mapIndexed { i, s -> suspend { delay(i * timings.nextPathAfter); s.connect(offer) } })
            // a Connected the actor never handles (the session ended) closes in discard()
            post(if (made != null) Input.Connected(made, offer) else Input.ConnectFailed)
        }
    }

    private suspend fun onConnected(made: Handshaken, offer: PathMessage.Offer) {
        connecting = null
        if (!direct.enabled.value || !relayUp || link != null) {
            made.close()
            checkOrphanSwitch()
            return
        }
        var l: DirectLink? = null
        try {
            val created = DirectLink(made, offer.offer, PathCrypto.resumeKey(offer.secret, offer.offer), timings, direct.now)
            l = created
            link = created
            // close() may have run while the key was derived (that does not check for it)
            currentCoroutineContext().ensureActive()
            negotiator.onConnected()
            created.start(
                scope,
                deliver = { m, size -> post(Input.FromDirect(created, m, size)) },
                onEnd = { reason -> post(Input.LinkEnded(created, reason)) },
                onRoute = { route -> post(Input.RouteChanged(created, route)) },
            )
            outbound.toDirect(created)
            // a link started in a cancelled scope never runs its reader, which would close it
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            // the session ended at a suspension point: nothing else will close this connection
            if (link === l) link = null
            l?.close("closed") ?: made.close()
            throw e
        } catch (_: Exception) {
            // the relay is going away under us: its reader will end the channel
            if (link === l) link = null
            l?.close("relay") ?: made.close()
            return
        }
        updatePath()
        checkOrphanSwitch()
    }

    /** The host's `path.switch` was read (reading already moved). */
    private suspend fun onSwitched(m: PathMessage.Switch) {
        if (m.path == PathKind.Relay) {
            // back to the relay, planned: follow (if the host started it); both are back, so the
            // host closes the connection
            val l = link ?: return
            if (outbound.writing != Leg.Relay) runCatching { outbound.toRelay(planned = true) }
            switchBackTimer?.cancel()
            switchBackTimer = null
            retire(l)
            updatePath()
            scheduleRetry()
            return
        }
        if (link?.conn == m.conn) updatePath() else checkOrphanSwitch()
    }

    /**
     * The host writes on a connection this client does not have (it answered an attempt this
     * client then gave up): nothing it sends there will arrive, so treat it as lost.
     */
    private suspend fun checkOrphanSwitch() {
        val reading = inbox.reading as? Leg.Direct ?: return
        if (connecting != null || link?.conn == reading.conn) return
        lose(reading.conn, "not connected", tellHost = true)
    }

    /** Planned switch back to the relay (direct connections turned off, §3.6). */
    private suspend fun switchBack() {
        val l = link ?: return
        runCatching { outbound.toRelay(planned = true) }
        if (inbox.reading == Leg.Relay) {
            // the host was not writing on it: it closes the connection once it reads this switch
            retire(l)
        } else {
            switchBackTimer?.cancel()
            switchBackTimer = timer(timings.switchBackWait, Input.SwitchBackTimeout)
        }
        updatePath()
    }

    // -----------------------------------------------------------------------------------------
    // Losses (§3.7) and the relay going away on a direct path (§3.8)
    // -----------------------------------------------------------------------------------------

    private suspend fun onPeerLost(m: PathMessage.Lost) {
        when {
            link?.conn == m.conn || inbox.reading == Leg.Direct(m.conn) -> lose(m.conn, m.reason, tellHost = false)
            m.conn in retired -> hostReset(m.conn)
        }
    }

    /**
     * After a planned switch back (§3.6) the host closes the connection once both directions are
     * back. Closing it here first can reach the host before it counts its own switch as written,
     * and the host then takes it for a loss (and resets the tunnel), so the client waits for the
     * host's close, and closes it itself only after [DirectTimings.switchBackWait].
     */
    private fun retire(l: DirectLink) {
        if (link === l) link = null
        stopRouteTimer()
        retiring?.takeIf { it !== l }?.close("switched back")
        retiring = l
        retired.remove(l.conn)
        retired.addLast(l.conn)
        while (retired.size > RETIRED_KEPT) retired.removeFirst()
        retireTimer?.cancel()
        retireTimer = timer(timings.switchBackWait, Input.RetireTimeout(l))
    }

    private fun endRetiring() {
        val l = retiring ?: return
        retiring = null
        retireTimer?.cancel()
        retireTimer = null
        l.close("switched back")
    }

    /**
     * The host reported a connection this client had already switched away from as lost: it saw
     * the connection end before the switch back was over, so it reset the tunnel. Its streams ended
     * without `end` and what was in flight gets no answer: requests fail (retryable) and the event
     * stream starts again, as after a loss on the client's side (§3.7).
     */
    private suspend fun hostReset(conn: String) {
        if (retiring?.conn == conn) endRetiring()
        retired.remove(conn)
        val stale = pending.keys()
        frags.reset()
        for (id in stale) pending.take(id)?.completeExceptionally(RemoteUnavailable(CHANGED, retryable = true))
        subscribe()
    }

    /**
     * The direct connection [conn] is gone without a planned switch: back to the relay ([tellHost]
     * writes `path.lost` there first), what was in flight fails with a retryable error, and the
     * event stream starts again so screens read the state again.
     */
    private suspend fun lose(conn: String, reason: String, tellHost: Boolean) {
        val l = link
        link = null
        l?.close(reason)
        stopRouteTimer()
        switchBackTimer?.cancel()
        switchBackTimer = null
        if (!relayUp) {
            end(LOST)
            return
        }
        val stale = pending.keys()
        try {
            outbound.toRelay(planned = false, lost = if (tellHost) PathMessage.Lost(conn, reason) else null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            end(LOST)
            return
        }
        frags.reset()
        val waiting = inbox.moveTo(Leg.Relay)
        updatePath()
        for (m in waiting) dispatch(m)
        for (id in stale) pending.take(id)?.completeExceptionally(RemoteUnavailable(CHANGED, retryable = true))
        subscribe()
        scheduleRetry()
    }

    private suspend fun onRelayLost(): Boolean {
        val l = link ?: return false
        if (outbound.writing != Leg.Direct(l.conn)) return false
        if (relayUp) {
            relayUp = false
            stopAsking()
            // the host switched once it sent the path.auth this client read; its path.switch may
            // have gone down with the relay
            for (m in inbox.moveTo(Leg.Direct(l.conn))) dispatch(m)
            graceTimer = timer(timings.grace, Input.GraceOver)
            updatePath()
        }
        return true
    }

    private fun updatePath() {
        val l = link
        val now = if (l != null && outbound.writing == Leg.Direct(l.conn) && inbox.reading == Leg.Direct(l.conn)) {
            ConnectionPath.Direct(l.kind, l.reach)
        } else {
            ConnectionPath.Relay
        }
        if (now != path) {
            path = now
            onPath(now)
        }
    }

    /** The session cannot go on (its direct connection is gone and so is the relay). */
    private fun end(reason: String) {
        val channel = relayChannel
        parent.launch { channel.close() }
        onEnded(this, reason)
    }

    companion object {
        private const val INPUT_CAPACITY = 64

        /** Retired connections remembered for a late `path.lost`. */
        private const val RETIRED_KEPT = 8

        const val LOST = "The connection to your computer was lost."
        const val CHANGED = "The connection to your computer changed. Try again."
    }
}

/** Runs [attempts] at once and returns the first non-null result; later ones are closed. */
internal object PathRace {
    suspend fun first(attempts: List<suspend () -> Handshaken?>): Handshaken? {
        val winner = CompletableDeferred<Handshaken?>()
        try {
            return kotlinx.coroutines.coroutineScope {
                val jobs = attempts.map { attempt ->
                    launch {
                        val made = attempt() ?: return@launch
                        if (!winner.complete(made)) made.close()
                    }
                }
                launch {
                    jobs.forEach { it.join() }
                    winner.complete(null)
                }
                val result = winner.await()
                jobs.forEach { it.cancel() }
                result
            }
        } catch (e: CancellationException) {
            // cancelled after a winner was chosen (the scope then throws instead of returning it,
            // even while only the losers wind down): nobody else will close it
            if (!winner.complete(null)) @OptIn(ExperimentalCoroutinesApi::class) winner.getCompleted()?.close()
            throw e
        }
    }
}
