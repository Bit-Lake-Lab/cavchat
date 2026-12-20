package com.bitlakelab.cavchat.tools.process

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.Writer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** A line a process wrote, and whether it came on stderr. */
data class OutputLine(val text: String, val stderr: Boolean)

/**
 * A child process read line by line: stdout and stderr as they come (one collector), stdin to
 * write to, the tail of stderr kept for "Show details", and a stop that takes its children with
 * it. The tools section runs `cavs-mesh import` through this.
 */
class LineProcess private constructor(private val process: Process, private val maxDetails: Int) {
    private val lines = Channel<OutputLine>(Channel.UNLIMITED)
    private val open = AtomicInteger(2)
    private val tail = StringBuilder()
    private val stdin: Writer = process.outputStream.bufferedWriter(Charsets.UTF_8)

    val pid: Long get() = process.pid()
    val alive: Boolean get() = process.isAlive

    /** Every line, stdout and stderr interleaved as they arrive; ends when both streams close. */
    val output: Flow<OutputLine> = lines.receiveAsFlow()

    init {
        reader(process.inputStream, stderr = false)
        reader(process.errorStream, stderr = true)
        running += this
        process.onExit().thenRun { running -= this }
    }

    private fun reader(stream: java.io.InputStream, stderr: Boolean) = thread(name = "tool-" + (if (stderr) "stderr" else "stdout"), isDaemon = true) {
        try {
            stream.bufferedReader(Charsets.UTF_8).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (stderr) keep(line)
                    lines.trySend(OutputLine(line, stderr))
                }
            }
        } catch (_: IOException) {
            // the process went away mid-line
        } finally {
            if (open.decrementAndGet() == 0) lines.close()
        }
    }

    private fun keep(line: String) = synchronized(tail) {
        tail.append(line).append('\n')
        if (tail.length > maxDetails) tail.delete(0, tail.length - maxDetails)
    }

    /** What the process wrote on stderr (its last [maxDetails] characters). */
    fun details(): String = synchronized(tail) { tail.toString() }

    /** Writes [line] and a newline to its stdin; false when it no longer reads. */
    fun writeLine(line: String): Boolean = try {
        synchronized(stdin) { stdin.write(line); stdin.write("\n"); stdin.flush() }
        true
    } catch (_: IOException) {
        false
    }

    fun closeInput() {
        runCatching { synchronized(stdin) { stdin.close() } }
    }

    /**
     * Stops it and every process it started: asked first (SIGTERM, so a tool can put a board back
     * as it was), then forced after [graceMs].
     */
    fun stop(graceMs: Long = 3_000) {
        val tree = process.descendants().toList()
        process.destroy()
        tree.forEach { it.destroy() }
        thread(name = "tool-stop", isDaemon = true) {
            if (!process.waitFor(graceMs, TimeUnit.MILLISECONDS)) process.destroyForcibly()
            tree.filter { it.isAlive }.forEach { it.destroyForcibly() }
        }
    }

    suspend fun exitCode(): Int = withContext(Dispatchers.IO) { process.onExit().await().exitValue() }

    companion object {
        /** The processes still running: stopped when the app quits, so none outlives it. */
        private val running = java.util.concurrent.ConcurrentHashMap.newKeySet<LineProcess>()

        init {
            Runtime.getRuntime().addShutdownHook(Thread({ running.toList().forEach { it.stop(graceMs = 1_000) } }, "tool-shutdown"))
        }

        /**
         * Starts [command] in [directory]. [environment] adds to (or, with [clearEnvironment],
         * replaces) the app's environment. A [firstLine] is written to stdin at once (a password:
         * never an argument, which other programs can see).
         */
        fun start(
            command: List<String>,
            directory: File? = null,
            environment: Map<String, String> = emptyMap(),
            clearEnvironment: Boolean = false,
            firstLine: String? = null,
            maxDetails: Int = 64 * 1024,
        ): LineProcess {
            val builder = ProcessBuilder(command).apply {
                directory?.let { directory(it) }
                environment().apply {
                    if (clearEnvironment) clear()
                    putAll(environment)
                }
            }
            val p = LineProcess(builder.start(), maxDetails)
            if (firstLine != null) p.writeLine(firstLine)
            return p
        }
    }
}
