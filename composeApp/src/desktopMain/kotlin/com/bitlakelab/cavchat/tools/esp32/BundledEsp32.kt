package com.bitlakelab.cavchat.tools.esp32

import com.bitlakelab.cavchat.DesktopBuildConfig
import com.bitlakelab.cavchat.tools.process.LineProcess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * What the desktop app carries for Tools › ESP32 (iagallery-esp32 docs/APP.md "What the app
 * ships"), put in its resources (`compose.application.resources.dir`) by the build from
 * `composeApp/esp32.json`:
 *
 * ```
 * esp32/
 *   iag-esp32 (.exe)   the tool, run only from a private copy that hashes to BuildConfig.ESP32_SHA256
 *   firmware/          what `flash` installs (firmware.json says its version)
 *   models/            the ESP32 hub's static copy, passed as `--hub`
 * ```
 *
 * A debug build ([DesktopBuildConfig.DEBUG]) can use another folder laid out the same way, or as
 * the tool's dist (`<commit>/<target>/iag-esp32`, `<commit>/firmware`, `<commit>/models`), named by
 * `CAVCHAT_ESP32_DIR`; its tool is checked against `CAVCHAT_ESP32_SHA256` when that is set.
 */
object BundledEsp32 {
    const val DIR = "esp32"

    fun fileName(osName: String = System.getProperty("os.name").orEmpty()) =
        if (osName.startsWith("Windows")) "iag-esp32.exe" else "iag-esp32"

    fun host(osName: String = System.getProperty("os.name").orEmpty()) = when {
        osName.startsWith("Mac") -> HostOs.Mac
        osName.startsWith("Windows") -> HostOs.Windows
        else -> HostOs.Linux
    }

    /** The dist's name for this computer (`darwin-arm64` …), as the pin names its targets. */
    fun target(osName: String = System.getProperty("os.name").orEmpty(), arch: String = System.getProperty("os.arch").orEmpty()): String {
        val a = if (arch.lowercase() in setOf("aarch64", "arm64")) "arm64" else "x64"
        val os = when (host(osName)) {
            HostOs.Mac -> "darwin"
            HostOs.Windows -> "windows"
            HostOs.Linux -> "linux"
        }
        return "$os-$a"
    }

    /** The bundle's files: the tool, the sha256 it must have (null: not checked), the firmware and the hub. */
    data class Located(val tool: File, val sha256: String?, val firmware: File, val hub: File, val firmwareVersion: String)

    fun locate(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
        debug: Boolean = DesktopBuildConfig.DEBUG,
        pinnedSha256: String = com.bitlakelab.cavchat.BuildConfig.ESP32_SHA256,
    ): Located? {
        val osName = property("os.name").orEmpty()
        val name = fileName(osName)
        if (debug) {
            env("CAVCHAT_ESP32_DIR")?.takeIf { it.isNotBlank() }?.let { path ->
                val dir = File(path).absoluteFile
                val tool = listOf(File(dir, name), File(File(dir, target(osName, property("os.arch").orEmpty())), name)).firstOrNull { it.isFile } ?: return null
                return located(tool, env("CAVCHAT_ESP32_SHA256")?.takeIf { it.isNotBlank() }?.lowercase(), dir)
            }
        }
        val expected = pinnedSha256.takeIf { it.isNotBlank() } ?: return null
        val resources = property("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File) ?: return null
        val dir = File(resources, DIR).absoluteFile
        val tool = File(dir, name).takeIf { it.isFile } ?: return null
        return located(tool, expected, dir)
    }

    private fun located(tool: File, sha256: String?, dir: File): Located? {
        val firmware = File(dir, "firmware")
        val hub = File(dir, "models")
        val version = firmwareVersion(File(firmware, "firmware.json")) ?: return null
        if (!File(hub, "esp32/v1/catalog.json").isFile) return null
        return Located(tool, sha256, firmware, hub, version)
    }

    /** `firmware.json`'s `version`. */
    internal fun firmwareVersion(file: File): String? = runCatching {
        ((Json.parseToJsonElement(file.readText()) as JsonObject)["version"] as? JsonPrimitive)?.content
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The bundle, run from a private copy of the tool under [spare] (made at the first command). */
    fun bundle(located: Located, spare: () -> File): Esp32Bundle = Esp32Bundle(
        runner = ProcessEsp32Runner {
            com.bitlakelab.cavchat.p2p.BundledP2p.privateCopy(located.tool, located.sha256, File(spare(), RUN_DIR))
                ?: throw IllegalStateException("${located.tool} doesn't match the tool this build was made with")
        },
        firmwareDir = located.firmware.absolutePath,
        hubDir = located.hub.absolutePath,
        firmwareVersion = located.firmwareVersion,
        host = host(),
    )

    /** The folder under the spare folder that holds the copy that runs. */
    internal const val RUN_DIR = "iag-esp32-run"
}

/**
 * Runs `iag-esp32` as a process: stdout lines to the wizard, stderr kept for "Show details". The
 * tool is resolved at the first command ([tool], a checked private copy) and kept.
 */
class ProcessEsp32Runner(private val tool: () -> File) : Esp32Runner {
    @Volatile
    private var resolved: File? = null

    private fun file(): File = resolved ?: synchronized(this) { resolved ?: tool().also { resolved = it } }

    override fun start(args: List<String>, input: String?): Esp32Run {
        val f = file()
        // stdin stays open: a line `stop` (or stdin closing) ends a story
        val p = LineProcess.start(listOf(f.absolutePath) + args, directory = f.parentFile, firstLine = input)
        return object : Esp32Run {
            override val stdout: Flow<String> = p.output.filterNot { it.stderr }.map { it.text }
            override fun send(line: String) {
                p.writeLine(line)
            }
            override fun cancel() = p.stop()
            override suspend fun exitCode(): Int = p.exitCode()
            override fun details(): String = p.details()
        }
    }
}
