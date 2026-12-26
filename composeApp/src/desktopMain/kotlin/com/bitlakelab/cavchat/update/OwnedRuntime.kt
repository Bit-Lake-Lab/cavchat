package com.bitlakelab.cavchat.update

import com.bitlakelab.cavchat.engine.serve.ServeEndpoint
import com.bitlakelab.cavchat.engine.serve.SharedRuntime
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The shared model runtime, when it runs this installation's `cavs-mesh` (one this app started,
 * from its resources): before an update replaces the installation it is stopped, so Windows can
 * replace the binary and the next start runs the new one (either app starts the runtime again
 * when it needs it, MODELS.md §3). A runtime started from CavCode's own binary, or from another
 * copy of CavChat, is left alone. The p2p sidecar and the tools run from copies in the app's data
 * and stop with the app.
 */
object OwnedRuntime {
    /** The runtime's pid when the state file names a live process whose binary is under [root]. */
    fun pid(
        root: File,
        stateFile: File = File(SharedRuntime.folder(), SharedRuntime.STATE_FILE),
        commandOf: (Long) -> String? = { pid -> ProcessHandle.of(pid).flatMap { it.info().command() }.orElse(null) },
        windows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows"),
    ): Long? {
        val pid = runCatching { stateFile.readText() }.getOrNull()?.let(ServeEndpoint::parse)?.pid ?: return null
        val command = commandOf(pid) ?: return null
        val base = runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)
        return pid.takeIf { isUnder(command, base, windows) }
    }

    /** Whether [path] is inside the folder [root] (case-insensitive on Windows). */
    fun isUnder(path: String, root: String, windows: Boolean): Boolean {
        fun norm(p: String) = p.replace('\\', '/').trimEnd('/').let { if (windows) it.lowercase() else it }
        val r = norm(root)
        return r.isNotEmpty() && norm(path).startsWith("$r/")
    }

    /** Asks [pid] to stop, then makes sure it has within [timeoutMs]; true when it is gone. */
    fun stop(pid: Long, timeoutMs: Long = 10_000): Boolean {
        val handle = ProcessHandle.of(pid).orElse(null) ?: return true
        handle.destroy()
        val exited = runCatching { handle.onExit().get(timeoutMs, TimeUnit.MILLISECONDS); true }.getOrDefault(false)
        if (exited) return true
        handle.destroyForcibly()
        return runCatching { handle.onExit().get(3, TimeUnit.SECONDS); true }.getOrDefault(!handle.isAlive)
    }
}
