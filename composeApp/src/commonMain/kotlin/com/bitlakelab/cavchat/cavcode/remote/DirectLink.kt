package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.p2p.EngineRoute
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.readInt
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writeInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** One byte stream to the host on a direct path: a TCP socket, or a pipe in tests. */
interface DuplexStream {
    val input: ByteReadChannel
    val output: ByteWriteChannel

    /** Closes both directions; safe to call more than once. */
    fun close()
}

/** Opens TCP connections (the socket factory the LAN path uses; replaced in tests). */
fun interface StreamConnector {
    /** Throws when the connection cannot be made; the caller bounds the time it takes. */
    suspend fun connect(address: IpAddress, port: Int): DuplexStream
}

/**
 * Raw TCP with Ktor's sockets, on the JVM, Android and iOS alike, to the address's bytes (no
 * name resolution). No TLS: frames are sealed.
 */
class KtorStreamConnector(private val selector: Lazy<SelectorManager> = lazy { SelectorManager(Dispatchers.IO) }) : StreamConnector {
    override suspend fun connect(address: IpAddress, port: Int): DuplexStream {
        val socket = aSocket(selector.value).tcp().connect(InetSocketAddress(address.bytes(), port)) { noDelay = true; keepAlive = true }
        return object : DuplexStream {
            override val input = socket.openReadChannel()
            override val output = socket.openWriteChannel(autoFlush = false)
            override fun close() = socket.close()
        }
    }
}

/** A direct connection broke the protocol: a bad length, a frame that does not open, not JSON. */
class PathProtocolException(message: String) : Exception(message)

/**
 * `cavcode-path/1` frames on a byte stream (DIRECT.md §3.4):
 * `length (u32 BE) || AES-256-GCM(key, nonce = 0^4 || counter, plaintext)`, one tunnel message
 * per frame, counters from 0 each way. Anything out of order or out of range throws, and the
 * caller closes the connection.
 */
class FrameChannel(private val stream: DuplexStream, private val cipher: FrameCipher) {
    private val writing = Mutex()

    /** Seals [text] as the next frame, after [prefix] (the preamble) when given, and flushes. */
    suspend fun write(text: String, prefix: ByteArray? = null) = writing.withLock {
        val plain = text.encodeToByteArray()
        if (plain.size > MAX_PLAINTEXT) throw PathProtocolException("a frame over ${MAX_PLAINTEXT / 1024} KiB")
        val sealed = cipher.seal(plain)
        val out = stream.output
        if (prefix != null) out.writeByteArray(prefix)
        out.writeInt(sealed.size)
        out.writeByteArray(sealed)
        out.flush()
    }

    /** The next frame's tunnel message; null for a kind this client does not know. */
    suspend fun read(): Frame {
        val length = stream.input.readInt()
        if (length !in MIN_FRAME..MAX_FRAME) throw PathProtocolException("frame length out of range")
        val sealed = stream.input.readByteArray(length)
        val plain = try {
            cipher.open(sealed)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw PathProtocolException("a frame that does not open")
        }
        val text = plain.decodeToString()
        val o = runCatching { Tunnel.json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw PathProtocolException("a frame that is not a JSON object")
        return Frame(Tunnel.decode(o), text.length)
    }

    /** One opened frame: its message (null when unknown) and its size, for the bounded buffers. */
    class Frame(val message: TunnelMessage?, val size: Int)

    companion object {
        const val MAX_PLAINTEXT = 1_048_576
        const val MIN_FRAME = 17
        const val MAX_FRAME = MAX_PLAINTEXT + 16
    }
}

/** Where a direct path goes, for the interface (DIRECT.md §3.9, §4.3). */
enum class Reach { ThisNetwork, Internet }

/**
 * A direct connection that passed its handshake (`path.auth` both ways), before it carries the
 * channel's traffic. [conn] is the attempt's id (base64url); the keys stay inside [frames]. The
 * byte stream may be a TCP socket ([LanPath]) or a stream the p2p engine provides (an `iroh`
 * path, whose [route] says where its QUIC connection runs): everything above it is the same.
 */
class Handshaken internal constructor(
    val kind: PathKind,
    val conn: String,
    internal val frames: FrameChannel,
    internal val stream: DuplexStream,
    internal val route: StateFlow<EngineRoute>? = null,
) {
    /** This network for a LAN connection; for iroh, by the address of its direct path (§4.3). */
    val reach: Reach get() = route?.value?.let(::reachOf) ?: Reach.ThisNetwork

    fun close() = stream.close()
}

/** Where a direct iroh path goes: a private address is this network, a public one the internet. */
internal fun reachOf(route: EngineRoute): Reach = if (route.private) Reach.ThisNetwork else Reach.Internet

/**
 * A live direct connection (DIRECT.md §3.7): delivers the tunnel messages it reads, answers
 * `path.ping` with `path.pong`, sends a ping after [DirectTimings.pingAfter] without sending,
 * and is lost after [DirectTimings.lossAfter] without receiving, on an error, or when closed.
 * [ended] completes once, with the reason.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DirectLink(
    private val connection: Handshaken,
    /** The offer it was made with and the key of its resume proofs (§3.8); the secret is not kept. */
    val offer: SecretBytes,
    val resumeKey: SecretBytes,
    private val timings: DirectTimings,
    private val now: () -> Long,
) {
    val kind: PathKind get() = connection.kind
    val conn: String get() = connection.conn
    val ended = CompletableDeferred<String>()

    /** Where the connection runs now, on an iroh stream; null on LAN. */
    val route: EngineRoute? get() = connection.route?.value

    /** The reach of its last direct route (an iroh path may pass through a relay for a moment). */
    @Volatile var reach: Reach = connection.reach
        private set

    private val lastSent = AtomicLong(now())
    private val lastReceived = AtomicLong(now())

    /**
     * Starts reading and the keepalive in [scope]; [deliver] gets every message but ping and pong,
     * [onRoute] every change of an iroh stream's route.
     */
    fun start(
        scope: CoroutineScope,
        deliver: suspend (TunnelMessage, Int) -> Unit,
        onEnd: suspend (String) -> Unit,
        onRoute: suspend (EngineRoute) -> Unit = {},
    ) {
        val reader = scope.launch {
            try {
                while (true) {
                    val frame = connection.frames.read()
                    lastReceived.store(now())
                    when (val m = frame.message) {
                        PathMessage.Ping -> send(Tunnel.encode(PathMessage.Pong))
                        PathMessage.Pong, null -> Unit
                        else -> deliver(m, frame.size)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PathProtocolException) {
                close(e.message ?: "protocol")
            } catch (_: Exception) {
                close("closed")
            }
        }
        val keepalive = scope.launch {
            while (true) {
                val t = now()
                if (t - lastReceived.load() >= timings.lossAfter) {
                    close("silent")
                    return@launch
                }
                if (t - lastSent.load() >= timings.pingAfter) {
                    runCatching { send(Tunnel.encode(PathMessage.Ping)) }
                }
                val nextPing = lastSent.load() + timings.pingAfter
                val nextLoss = lastReceived.load() + timings.lossAfter
                delay((minOf(nextPing, nextLoss) - now()).coerceAtLeast(1))
            }
        }
        val routes = connection.route?.let { flow ->
            scope.launch {
                flow.collect { r ->
                    if (r.direct) reach = reachOf(r)
                    onRoute(r)
                }
            }
        }
        scope.launch {
            val reason = ended.await()
            reader.cancel()
            keepalive.cancel()
            routes?.cancel()
            onEnd(reason)
        }
    }

    /** Sends one tunnel message (an already fragmented part); a failure loses the connection. */
    suspend fun send(text: String) {
        try {
            connection.frames.write(text)
            lastSent.store(now())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            close("write failed")
            throw RemoteUnavailable("The direct connection to your computer was lost.", retryable = true)
        }
    }

    /** Ends the connection; [reason] goes to [ended] unless it already ended. */
    fun close(reason: String = "closed") {
        ended.complete(reason)
        connection.close()
    }
}

/** The timings of DIRECT.md §6, injectable for tests; client-side choices are marked. */
data class DirectTimings(
    /** Client choice: no answer to `path.hello` in this time means the host does not speak `cavcode-path/1`. */
    val offerWait: Long = 15_000,
    val connectTimeout: Long = 3_000,
    val stagger: Long = 150,
    /** With several paths offered, each starts this long after the one before (`lan`, then `iroh`, §4.3). */
    val nextPathAfter: Long = 300,
    /** How long the engine may take to dial an iroh offer. */
    val irohDial: Long = 10_000,
    /** An iroh path carries traffic only while direct: the wait for one after `path.auth`, and how long it may pass through an iroh relay (§4.3). */
    val directWait: Long = 10_000,
    /** Client choice: how long a path may take to get ready for `path.hello` (the engine starting). */
    val pathPrepare: Long = 5_000,
    val handshake: Long = 5_000,
    val pingAfter: Long = 15_000,
    val lossAfter: Long = 45_000,
    /** A new offer after a refusal, a failed attempt or a loss; then only on a network change or the foreground. */
    val retry: List<Long> = listOf(30_000, 120_000, 600_000),
    /** How long a direct path lives without the relay. */
    val grace: Long = 600_000,
    /** Client choice: how long to wait for `path.resumed`. */
    val resumeWait: Long = 10_000,
    /** Client choice: how long to wait for the host's `path.switch` back to the relay before closing. */
    val switchBackWait: Long = 10_000,
    /** Messages held while the other path is read (§3.6). */
    val heldLimitBytes: Long = 16L * 1024 * 1024,
)
