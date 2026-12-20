package com.bitlakelab.cavchat.cavcode.remote

import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.readInt
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writeInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** What the app says about itself in a local session's `path.info` (DIRECT.md §5.4 step 5). */
data class LocalClientInfo(val name: String, val platform: String)

/** What CavCode said about its computer in `path.info`. */
data class LocalHostInfo(val name: String, val project: String?, val appVersion: String?, val deviceId: String?)

/**
 * A local session's stream (DIRECT.md §5.4) as the channel of a tunnel session. Messages are
 * `length (u32 big-endian) || UTF-8 JSON`, at most 1 MiB, with no encryption of their own: QUIC
 * encrypts them and the engine bound both certified device keys to the connection. Kept alive like
 * a direct connection (§3.7): `path.ping` after [DirectTimings.pingAfter] without sending, a loss
 * after [DirectTimings.lossAfter] without receiving.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class LocalChannel private constructor(
    private val stream: DuplexStream,
    override val id: String,
    /** The host's `path.info`. */
    val host: LocalHostInfo,
    private val timings: DirectTimings,
    private val now: () -> Long,
) : TunnelChannel {
    override val features: Set<String> = emptySet()
    override val irohRelays: List<String> = emptyList()

    private val writing = Mutex()
    private val lastSent = AtomicLong(now())
    private val lastReceived = AtomicLong(now())
    private val closed = AtomicBoolean(false)

    override suspend fun send(part: String) = write(stream, writing, part).also { lastSent.store(now()) }

    override suspend fun close() {
        if (closed.compareAndSet(expectedValue = false, newValue = true)) stream.close()
    }

    val isClosed: Boolean get() = closed.load()

    /**
     * Reads until the stream ends, the peer goes silent or breaks the framing; [deliver] gets every
     * tunnel message but ping and pong (and kinds of other paths, which mean nothing here).
     */
    suspend fun pump(scope: CoroutineScope, deliver: suspend (TunnelMessage, Int) -> Unit) {
        val keepalive = scope.launch {
            while (true) {
                val t = now()
                if (t - lastReceived.load() >= timings.lossAfter) {
                    close()
                    return@launch
                }
                if (t - lastSent.load() >= timings.pingAfter) runCatching { send(Tunnel.encode(PathMessage.Ping)) }
                val next = minOf(lastSent.load() + timings.pingAfter, lastReceived.load() + timings.lossAfter)
                delay((next - now()).coerceAtLeast(100))
            }
        }
        try {
            while (true) {
                val text = read(stream)
                lastReceived.store(now())
                val message = runCatching { Tunnel.decode(text) }.getOrElse { throw PathProtocolException("not JSON") }
                when (message) {
                    PathMessage.Ping -> send(Tunnel.encode(PathMessage.Pong))
                    PathMessage.Pong, null -> Unit
                    else -> deliver(message, text.length)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // the stream ended, went silent or broke the framing: the session is over
        } finally {
            keepalive.cancel()
            close()
        }
    }

    companion object {
        const val MAX_MESSAGE = 1_048_576
        private const val INFO = "path.info"
        private const val VERSION = 1

        /**
         * Starts the session on [stream], just opened by the engine (certificates checked): sends
         * this app's `path.info` and waits for the host's, within [DirectTimings.handshake].
         * Throws when the host does not answer with one; the stream is closed then.
         */
        suspend fun open(stream: DuplexStream, id: String, info: LocalClientInfo, timings: DirectTimings, now: () -> Long): LocalChannel {
            val writing = Mutex()
            try {
                write(
                    stream, writing,
                    buildJsonObject {
                        put("t", INFO); put("v", VERSION); put("name", info.name.take(60)); put("platform", info.platform)
                    }.toString(),
                )
                val first = withTimeoutOrNull(timings.handshake) { read(stream) } ?: throw PathProtocolException("no path.info in time")
                val o = runCatching { Tunnel.json.parseToJsonElement(first).jsonObject }.getOrNull()
                if (o == null || o.text("t") != INFO || (o["v"] as? JsonPrimitive)?.intOrNull != VERSION) {
                    throw PathProtocolException("the host did not start with path.info")
                }
                val host = LocalHostInfo(
                    name = o.text("name")?.takeIf { it.isNotBlank() } ?: "Computer",
                    project = o.text("project"),
                    appVersion = o.text("app_version"),
                    deviceId = o.text("device_id"),
                )
                return LocalChannel(stream, id, host, timings, now)
            } catch (e: Throwable) {
                stream.close()
                throw e
            }
        }

        private suspend fun write(stream: DuplexStream, lock: Mutex, text: String) = lock.withLock {
            val bytes = text.encodeToByteArray()
            if (bytes.size > MAX_MESSAGE) throw PathProtocolException("message too large")
            stream.output.writeInt(bytes.size)
            stream.output.writeByteArray(bytes)
            stream.output.flush()
        }

        private suspend fun read(stream: DuplexStream): String {
            val length = stream.input.readInt()
            if (length < 0 || length > MAX_MESSAGE) throw PathProtocolException("message too large")
            return stream.input.readByteArray(length).decodeToString()
        }

        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    }
}

/** An open local session (DIRECT.md §5.4), its `path.info` exchanged, ready for a tunnel. */
class LocalSession internal constructor(internal val channel: LocalChannel) {
    val host: LocalHostInfo get() = channel.host
}

/** What [LocalDialer.open] came to. */
sealed interface LocalDial {
    class Opened(val session: LocalSession) : LocalDial

    /** Not found here, local sessions off, or the dial failed. */
    data object Failed : LocalDial

    /**
     * A computer the account does not list, while the account answers without a revocation list:
     * whether its session was ended could not be checked, so no session was opened (DIRECT.md §5.2).
     */
    data object Unchecked : LocalDial
}

/**
 * Opens a local session with a computer found on this network, for a connection that cannot reach
 * the relay (DIRECT.md §5.5 step 2).
 */
fun interface LocalDialer {
    /**
     * A session with the computer of [deviceId]. [listed]: the account lists it (the relay is out of
     * reach); otherwise it is found only here and needs a fresh revocation list while online.
     */
    suspend fun open(deviceId: String, listed: Boolean): LocalDial

    /** Whether the computer of [deviceId] is found on this network now. */
    fun isNearby(deviceId: String): Boolean = false
}
