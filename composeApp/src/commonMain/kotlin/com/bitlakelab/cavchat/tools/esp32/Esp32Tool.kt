package com.bitlakelab.cavchat.tools.esp32

import kotlinx.coroutines.flow.Flow

/** One run of `cav-esp32`: its stdout lines (NDJSON) until it exits. */
interface Esp32Run {
    val stdout: Flow<String>

    /** A line to its stdin (`stop` ends a story). */
    fun send(line: String)

    /** Stops it, and whatever it started. */
    fun cancel()

    suspend fun exitCode(): Int

    /** What it wrote for people (stderr), for "Show details". */
    fun details(): String
}

/** Starts `cav-esp32` (the real tool on a computer, or a stand-in). */
fun interface Esp32Runner {
    /** Runs it with [args]; [input] goes to stdin first (a Wi-Fi password: never an argument). */
    fun start(args: List<String>, input: String?): Esp32Run
}

enum class HostOs { Mac, Windows, Linux }

/**
 * What the build carries for the ESP32: the tool, the firmware it flashes (its version) and the
 * ESP32 model hub's static copy.
 */
class Esp32Bundle(
    val runner: Esp32Runner,
    val firmwareDir: String,
    val hubDir: String,
    /** The firmware version this app installs (`firmware.json`). */
    val firmwareVersion: String,
    val host: HostOs,
)

/** The arguments of each command the app runs (APP.md "Commands"). */
object Esp32Commands {
    fun ports() = listOf("ports", "--json")
    fun probe(port: String) = listOf("probe", "--json", "--port", port)
    fun status(port: String) = listOf("status", "--json", "--port", port)
    fun flash(port: String, firmware: String, eraseAll: Boolean) =
        listOf("flash", "--json", "--port", port, "--firmware", firmware) + if (eraseAll) listOf("--erase-all") else emptyList()
    fun models(port: String, hub: String) = listOf("models", "--json", "--port", port, "--hub", hub)
    fun install(port: String, id: String, hub: String, erase: Boolean) =
        listOf("install", id, "--json", "--port", port, "--hub", hub) + if (erase) listOf("--erase") else emptyList()
    fun use(port: String, id: String) = listOf("use", id, "--json", "--port", port)
    fun erase(port: String) = listOf("erase", "--json", "--port", port)
    fun reboot(port: String) = listOf("reboot", "--json", "--port", port)
    fun ask(port: String, prompt: String, max: Int? = null) =
        listOf("ask", "--json", "--port", port) + (max?.let { listOf("--max", "$it") } ?: emptyList()) + listOf("--", prompt)
    fun wifiScan(port: String) = listOf("wifi", "--json", "--port", port, "--scan")
    /** The password goes to stdin (`--password-stdin`). */
    fun wifiJoin(port: String, ssid: String) = listOf("wifi", "--json", "--port", port, "--ssid", ssid, "--password-stdin")
    fun wifiOff(port: String) = listOf("wifi", "--json", "--port", port, "--off")
    fun accessPoint(port: String, on: Boolean) = listOf("wifi", "--json", "--port", port, "--ap", if (on) "on" else "off")
}

/** `0.2.0` against `0.1.10`: negative when [a] is older. Parts that are not numbers count as 0. */
fun compareVersions(a: String, b: String): Int {
    val x = a.trim().removePrefix("v").split('.', '-', '+').map { it.toIntOrNull() ?: 0 }
    val y = b.trim().removePrefix("v").split('.', '-', '+').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
        if (d != 0) return d
    }
    return 0
}
