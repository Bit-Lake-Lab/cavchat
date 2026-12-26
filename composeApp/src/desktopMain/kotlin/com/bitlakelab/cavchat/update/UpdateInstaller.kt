package com.bitlakelab.cavchat.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A command's exit code and the end of its output. */
data class CommandResult(val exit: Int, val output: String)

/** Runs a command and waits for it (a stand-in in the tests). */
fun interface Commands {
    fun run(command: List<String>, timeoutSeconds: Long): CommandResult
}

/** Starts a process that outlives the app, its output appended to a log (a stand-in in the tests). */
fun interface Spawner {
    fun spawn(command: List<String>, log: File)
}

object SystemCommands : Commands {
    override fun run(command: List<String>, timeoutSeconds: Long): CommandResult = try {
        val p = ProcessBuilder(command).redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(nullFile())).start()
        val out = StringBuilder()
        val reader = Thread({
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line -> synchronized(out) { out.appendLine(line); if (out.length > 16_384) out.delete(0, out.length - 16_384) } }
            }
        }, "update-command").apply { isDaemon = true; start() }
        if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            CommandResult(-1, "timed out after $timeoutSeconds s")
        } else {
            reader.join(2_000)
            CommandResult(p.exitValue(), synchronized(out) { out.toString() })
        }
    } catch (e: Exception) {
        CommandResult(-2, "${e.javaClass.simpleName}: ${e.message}")
    }
}

object SystemSpawner : Spawner {
    override fun spawn(command: List<String>, log: File) {
        log.parentFile?.mkdirs()
        ProcessBuilder(command)
            .redirectInput(ProcessBuilder.Redirect.from(nullFile()))
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            .redirectErrorStream(true)
            .start()
    }
}

private fun nullFile() = File(if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "NUL" else "/dev/null")

/** Why an update did not go through, for the message the dialog shows. */
enum class FailReason {
    /** The manifest or the installer could not be fetched. */
    Network,
    /** The download is not the file the manifest lists. */
    Verification,
    /** The new app is not signed by us (macOS). */
    Signature,
    /** The user turned down the permission prompt. */
    Cancelled,
    /** The installer ran and failed. */
    Install,
}

/** What finishing an update by hand looks like. */
enum class ManualKind {
    /** Finder shows the DMG: drag the app to its folder. */
    MacDmg,
    /** The desktop's installer shows the .deb. */
    LinuxDeb,
}

sealed interface InstallOutcome {
    /**
     * The new version is ready to take over: [handOver] starts the helper that finishes once the
     * app has quit (waiting for [handOver]'s pids too), and starts the app again.
     */
    class Restart(val handOver: (waitPids: List<Long>) -> Unit) : InstallOutcome

    /** The update can't be done from here: [file] is open for the user to install by hand. */
    data class Manual(val kind: ManualKind, val file: File) : InstallOutcome

    data class Failed(val reason: FailReason, val detail: String) : InstallOutcome
}

/**
 * Installs a downloaded, checked installer over the installation the app runs from.
 *
 * - macOS: the DMG is mounted out of sight, its app copied next to the installed one and its
 *   signature checked (ours, Developer ID, team [MacCommands.TEAM_ID]); after the app quits a
 *   helper swaps the two bundles and opens the app. A bundle the user can't replace (another
 *   user's, a read-only place) gets the DMG opened in Finder instead.
 * - Windows: after the app quits a helper runs the MSI, which upgrades the installation in place,
 *   and starts the app again, upgraded or not.
 * - Linux: the .deb is installed through pkexec (the desktop asks for the password) while the app
 *   waits; then the app starts again. Without pkexec, or when it may not ask, the desktop's
 *   package installer opens the .deb.
 */
class UpdateInstaller(
    /** `updates/` in the app's data: the helpers, their log and the outcome they leave. */
    private val dir: File,
    private val commands: Commands = SystemCommands,
    private val spawner: Spawner = SystemSpawner,
    private val pid: Long = ProcessHandle.current().pid(),
    /** The app's environment: its own variables go to the app started after the update (macOS). */
    private val env: Map<String, String> = System.getenv(),
    private val userName: String = System.getProperty("user.name").orEmpty(),
    private val isRoot: () -> Boolean = { commands.run(listOf("/usr/bin/id", "-u"), 5).let { it.exit == 0 && it.output.trim() == "0" } },
    private val canRun: (String) -> Boolean = { File(it).canExecute() },
) {
    val result: File get() = File(dir, RESULT_FILE)
    private val log: File get() = File(dir, LOG_FILE)

    suspend fun install(target: InstallTarget, file: File): InstallOutcome = withContext(Dispatchers.IO) {
        dir.mkdirs()
        result.delete()
        when (target) {
            is InstallTarget.MacBundle -> mac(target.bundle, file)
            is InstallTarget.WindowsMsi -> windows(target.exe, file)
            is InstallTarget.LinuxDeb -> linux(target.launcher, file)
            is InstallTarget.Manual -> InstallOutcome.Failed(FailReason.Install, target.why)
        }
    }

    /** Whether the app may replace [bundle] where it is: its own bundle, in a folder it can write. */
    fun canReplace(bundle: File): Boolean {
        if ("/AppTranslocation/" in bundle.path) return false
        val parent = bundle.absoluteFile.parentFile ?: return false
        return runCatching {
            Files.isWritable(parent.toPath()) && Files.isWritable(bundle.toPath()) &&
                Files.getOwner(bundle.toPath()).name == userName
        }.getOrDefault(false)
    }

    /** Where the new bundle is copied before the swap: hidden, next to [bundle]. */
    fun stagedFor(bundle: File): File = File(bundle.absoluteFile.parentFile, ".${bundle.name}.update")

    private fun mac(bundle: File, dmg: File): InstallOutcome {
        if (!canReplace(bundle)) return openByHand(MacCommands.open(dmg), ManualKind.MacDmg, dmg)
        val mount = File(dir, "mount-${System.nanoTime().toString(36)}")
        val attach = commands.run(MacCommands.attach(dmg, mount), 120)
        if (attach.exit != 0) return InstallOutcome.Failed(FailReason.Install, "hdiutil attach: ${attach.output.trim()}")
        val staged = stagedFor(bundle)
        try {
            val apps = mount.listFiles { f -> f.isDirectory && f.name.endsWith(".app") }.orEmpty()
            val app = apps.singleOrNull() ?: return InstallOutcome.Failed(FailReason.Install, "the DMG holds ${apps.size} apps")
            staged.deleteRecursively()
            val copy = commands.run(MacCommands.ditto(app, staged), 600)
            if (copy.exit != 0) {
                staged.deleteRecursively()
                return InstallOutcome.Failed(FailReason.Install, "ditto: ${copy.output.trim()}")
            }
            // what is checked is the copy that will run
            val verify = commands.run(MacCommands.verify(staged), 300)
            if (verify.exit != 0) {
                staged.deleteRecursively()
                return InstallOutcome.Failed(FailReason.Signature, verify.output.trim())
            }
        } finally {
            if (commands.run(MacCommands.detach(mount), 60).exit != 0) commands.run(MacCommands.detach(mount, force = true), 60)
            mount.delete()
        }
        return InstallOutcome.Restart { _ ->
            val script = File(dir, "cavchat-update.sh").apply { writeText(MacCommands.HELPER) }
            spawner.spawn(MacCommands.helper(script, pid, bundle, staged, result, passedEnv()), log)
        }
    }

    private fun windows(exe: File, msi: File): InstallOutcome = InstallOutcome.Restart { waitPids ->
        val script = File(dir, "cavchat-update.ps1").apply { writeText(WindowsCommands.HELPER) }
        spawner.spawn(WindowsCommands.helper(script, listOf(pid) + waitPids, msi, exe, result, File(dir, MSI_LOG_FILE)), log)
    }

    private fun linux(launcher: File, deb: File): InstallOutcome {
        val root = isRoot()
        val command = LinuxCommands.install(deb, root, canRun("/usr/bin/pkexec"), canRun("/usr/bin/apt-get"))
            ?: return openByHand(LinuxCommands.open(deb), ManualKind.LinuxDeb, deb)
        // the password window and the install itself (apt may wait for another apt to finish)
        val r = commands.run(command, 1_800)
        log.appendText("${command.joinToString(" ")}\nexit ${r.exit}\n${r.output}\n")
        return when {
            r.exit == 0 -> InstallOutcome.Restart { _ ->
                spawner.spawn(LinuxCommands.relaunch(pid, launcher, canRun("/usr/bin/setsid")), log)
            }
            !root && r.exit == LinuxCommands.PKEXEC_DISMISSED -> InstallOutcome.Failed(FailReason.Cancelled, "the password window was closed")
            !root && r.exit == LinuxCommands.PKEXEC_REFUSED -> openByHand(LinuxCommands.open(deb), ManualKind.LinuxDeb, deb)
            else -> InstallOutcome.Failed(FailReason.Install, "${command.drop(if (root) 0 else 1).first()} exit ${r.exit}: ${r.output.trim().takeLast(400)}")
        }
    }

    private fun openByHand(command: List<String>, kind: ManualKind, file: File): InstallOutcome {
        val r = commands.run(command, 30)
        return if (r.exit == 0) InstallOutcome.Manual(kind, file)
        else InstallOutcome.Failed(FailReason.Install, "${command.first()}: ${r.output.trim()}")
    }

    /** The app's own variables (`CAVCHAT_*`, the former `IAG_*`), for the app started after the update. */
    private fun passedEnv(): Map<String, String> =
        env.filterKeys { it.startsWith("CAVCHAT_") || it.startsWith("IAG_") }.filterValues { '\n' !in it }

    companion object {
        /** What a helper leaves for the next start: `ok` or `failed:<why>`. */
        const val RESULT_FILE = "update-result.txt"
        const val LOG_FILE = "update.log"
        const val MSI_LOG_FILE = "msiexec.log"
    }
}
