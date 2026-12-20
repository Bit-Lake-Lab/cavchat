package com.bitlakelab.cavchat.p2p

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.io.IOException
import java.io.Reader
import java.io.Writer
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * The engine as the `cavchat-p2p` sidecar process (ENGINE_API.md "Sidecar"): one JSON object per
 * line on its stdin and stdout. Replies carry the command's `id`; every other line is an event,
 * the `stream_data` bytes decoded from base64. One thread reads stdout; when it ends (the process
 * exited, or wrote a line longer than [MAX_LINE]) every waiting command fails and the next event
 * poll throws, so [P2pEngine] treats the engine as gone.
 */
class SidecarBackend internal constructor(private val process: Process) : P2pBackend {
    private val stdin: Writer = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val ids = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<String>>()

    // bounded: a caller that stops polling stops this reader, then the sidecar's stdout, then its streams
    private val events = Channel<RawEvent>(EVENT_QUEUE)
    @Volatile private var dead: IOException? = null

    private val reader = thread(name = "cavchat-p2p-stdout", isDaemon = true) {
        val failure = runCatching { read(BoundedLines(process.inputStream.reader(Charsets.UTF_8), MAX_LINE)) }.exceptionOrNull()
        val gone = IOException("the cavchat-p2p sidecar stopped", failure)
        dead = gone
        pending.values.forEach { it.completeExceptionally(gone) }
        pending.clear()
        events.close(gone)
    }

    private fun read(input: BoundedLines) {
        while (true) {
            val line = input.next() ?: return
            val o = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
            val id = o["id"]
            if (id != null) {
                val n = (id as? JsonPrimitive)?.longOrNull ?: continue
                pending.remove(n)?.complete(line)
                continue
            }
            val event = if ((o["type"] as? JsonPrimitive)?.contentOrNull == "stream_data") {
                val data = (o["data"] as? JsonPrimitive)?.contentOrNull
                val bytes = data?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() } ?: continue
                RawEvent(JsonObject(o - "data").toString(), bytes)
            } else {
                RawEvent(line)
            }
            runBlocking { events.send(event) }
        }
    }

    override suspend fun request(method: String, params: String, blob: ByteArray?): String {
        dead?.let { throw it }
        val id = ids.incrementAndGet()
        val reply = CompletableDeferred<String>()
        pending[id] = reply
        val line = buildString(params.length + 64 + (blob?.size?.times(4)?.div(3) ?: 0)) {
            append("{\"id\":").append(id)
            append(",\"method\":").append(JsonPrimitive(method).toString())
            append(",\"params\":").append(params.ifBlank { "{}" })
            if (blob != null) append(",\"data\":\"").append(Base64.getEncoder().encodeToString(blob)).append('"')
            append("}\n")
        }
        try {
            withContext(Dispatchers.IO) {
                synchronized(stdin) {
                    stdin.write(line)
                    stdin.flush()
                }
            }
        } catch (e: IOException) {
            pending.remove(id)
            throw IOException("the cavchat-p2p sidecar stopped", e)
        }
        // the reader completes it, or fails it when the process exits
        return try {
            reply.await()
        } finally {
            pending.remove(id)
        }
    }

    override suspend fun nextEvent(timeoutMs: Int): RawEvent? =
        // select takes an event atomically: withTimeoutOrNull around receive() can drop one that
        // arrives as the timeout fires
        select {
            events.onReceiveCatching { r -> r.getOrNull() ?: throw (dead ?: IOException("the cavchat-p2p sidecar stopped")) }
            onTimeout(timeoutMs.toLong()) { null }
        }

    override suspend fun write(streamId: Long, data: ByteArray): Long {
        if (data.size > P2pWire.MAX_WRITE) return P2pWire.WRITE_TOO_LARGE
        val params = "{\"stream_id\":$streamId}"
        repeat(BUSY_RETRIES) {
            val reply = try {
                Json.parseToJsonElement(request("write", params, data)).jsonObject
            } catch (_: IOException) {
                return P2pWire.WRITE_CLOSED
            }
            if ((reply["ok"] as? JsonPrimitive)?.contentOrNull == "true") {
                return (reply["written"] as? JsonPrimitive)?.longOrNull ?: data.size.toLong()
            }
            when ((reply["code"] as? JsonPrimitive)?.contentOrNull) {
                // the stream's queue is full: an earlier write of it answers soon
                "BUSY" -> delay(BUSY_WAIT_MS)
                "NO_STREAM" -> return P2pWire.WRITE_NO_STREAM
                "STREAM_CLOSED" -> return P2pWire.WRITE_CLOSED
                "TOO_LARGE" -> return P2pWire.WRITE_TOO_LARGE
                "INVALID_ARGS" -> return P2pWire.WRITE_INVALID
                else -> return P2pWire.WRITE_INTERNAL
            }
        }
        return P2pWire.WRITE_INTERNAL
    }

    /** Closes stdin (the sidecar shuts its engine down and exits), then makes sure the process ends. */
    override fun close() {
        runCatching { synchronized(stdin) { stdin.close() } }
        thread(name = "cavchat-p2p-exit", isDaemon = true) {
            if (!process.waitFor(EXIT_WAIT_S, TimeUnit.SECONDS)) {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
    }

    companion object {
        /**
         * The longest line read from the sidecar, in characters (its JSON is ASCII): a write's 2 MiB
         * in base64 is under 3 MiB. A longer line is a broken sidecar, not one to buffer without end.
         */
        const val MAX_LINE = 4 * 1024 * 1024

        private const val EVENT_QUEUE = 256
        private const val BUSY_RETRIES = 200
        private const val BUSY_WAIT_MS = 10L

        /** The sidecar shuts its engine down within 4 s of stdin closing. */
        private const val EXIT_WAIT_S = 6L
    }
}

/**
 * Lines of [input] without their `\n` (or `\r\n`), like [BufferedReader.readLine], but none
 * longer than [maxChars]: past that [next] throws instead of growing a buffer without end.
 */
internal class BoundedLines(private val input: Reader, private val maxChars: Int) {
    private val buf = CharArray(64 * 1024)
    private var pos = 0
    private var end = 0

    /** The next line, or null at the end of the input. */
    fun next(): String? {
        val line = StringBuilder()
        while (true) {
            if (pos == end) {
                val n = input.read(buf)
                if (n < 0) return if (line.isEmpty()) null else line.toString()
                pos = 0
                end = n
            }
            var i = pos
            while (i < end && buf[i] != '\n') i++
            if (line.length + (i - pos) > maxChars) throw IOException("a cavchat-p2p line longer than $maxChars characters")
            line.appendRange(buf, pos, i)
            if (i < end) {
                pos = i + 1
                if (line.endsWith('\r')) line.setLength(line.length - 1)
                return line.toString()
            }
            pos = end
        }
    }
}
