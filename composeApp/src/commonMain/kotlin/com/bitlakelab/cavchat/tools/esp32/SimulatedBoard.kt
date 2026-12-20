package com.bitlakelab.cavchat.tools.esp32

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A stand-in for `iag-esp32` and a board on USB, answering as APP.md says: the wizard's tests and
 * the snapshot scenes run on it. Each command waits [stepMs] between its events; a `pause…` makes
 * it stop at that point until it is cancelled (a scene that holds still).
 */
class SimulatedBoard(
    var plugged: Boolean = true,
    /** Our system's version on the board; null for a blank board (or one running something else). */
    var system: String? = "0.2.1",
    var chip: String = "esp32",
    var flashSize: Long = 4L * 1024 * 1024,
    /** The models the store holds whole, by id. */
    val store: MutableSet<String> = mutableSetOf(),
    /** The model that runs. */
    var running: String? = null,
    /** Another program has the port. */
    var portBusy: Boolean = false,
    var stepMs: Long = 0,
    val port: String = "/dev/cu.usbserial-0001",
    val catalog: List<CatalogEntry> = defaultCatalog,
    /** The password the board joins its Wi-Fi with. */
    var wifiPassword: String = "secret",
    var pauseFlashAt: Float? = null,
    var pauseInstallAt: Float? = null,
    var pauseStoryAfter: Int? = null,
    var apPassword: String? = "cavchat-8421",
    /** The joined network is in range: out of it, the board keeps trying (and, as after three tries, its own network comes up). */
    var networkInRange: Boolean = true,
    /** The networks a scan misses, by the scan's number (1, 2 …): a real scan misses some. */
    var missedOnScan: (Int) -> Set<String> = { emptySet() },
) : Esp32Runner {
    data class CatalogEntry(val id: String, val name: String, val language: String, val prompt: String, val bytes: Long, val story: String, val description: String)

    /** Every command started, with what went to its stdin (for a Wi-Fi password: never in args). */
    val calls = mutableListOf<Pair<List<String>, String?>>()
    var joined: String? = null
    private var scans = 0
    /** `stop` lines the app wrote (a story's or an install's stop). */
    var stopLines = 0
    var apOn = true

    /** Runs that are going on: [unplug] ends them as a pulled cable does. */
    private val live = mutableListOf<SimRun>()

    fun unplug() {
        plugged = false
        live.toList().forEach { it.pull() }
    }

    override fun start(args: List<String>, input: String?): Esp32Run {
        calls += args to input
        return SimRun(args, input).also { live += it }
    }

    private class Stop(val code: String, val why: String) : Exception(why)

    private inner class SimRun(val args: List<String>, val input: String?) : Esp32Run {
        private val cancelled = CompletableDeferred<String>()
        private val stopLine = CompletableDeferred<Unit>()
        private val exit = CompletableDeferred<Int>()

        fun pull() {
            cancelled.complete("io")
        }

        override val stdout: Flow<String> = flow {
            val code = try {
                command(this)
                0
            } catch (s: Stop) {
                emit(json("error") { put("code", s.code); put("message", s.why) })
                1
            } finally {
                live -= this@SimRun
            }
            exit.complete(code)
        }

        override fun send(line: String) {
            if (line.trim() == "stop") {
                stopLines++
                stopLine.complete(Unit)
            }
        }

        override fun cancel() {
            cancelled.complete("cancelled")
        }

        override suspend fun exitCode(): Int = exit.await()

        override fun details(): String = "iag-esp32 ${args.joinToString(" ")}"

        private suspend fun step(ms: Long = stepMs) {
            val why = if (ms <= 0) cancelled.takeIf { it.isCompleted }?.await() else withTimeoutOrNull(ms) { cancelled.await() }
            why?.let { throw stopFor(it) }
        }

        private suspend fun hold(): Nothing = throw stopFor(cancelled.await())

        private fun stopFor(why: String) =
            if (why == "io") Stop("io", "the port went away") else Stop("cancelled", "stopped")

        private fun opt(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }

        private suspend fun command(out: FlowCollector<String>) {
            when (args.first()) {
                "ports" -> {
                    out.emit(json("ports") {
                        put("ports", buildJsonArray {
                            if (plugged) add(buildJsonObject {
                                put("port", port)
                                put("usb", buildJsonObject {
                                    put("vid", "10c4"); put("pid", "ea60"); put("manufacturer", "Silicon Labs")
                                    put("product", "CP2102N USB to UART Bridge Controller"); put("serial", "0001")
                                })
                                put("likely", true)
                            })
                        })
                    })
                    return
                }
            }
            if (!plugged || opt("--port") != port) throw Stop("no_board", "no ESP32 serial port found: plug the board in")
            if (portBusy) throw Stop("port_busy", "$port is open in another program")
            step()
            val needsSystem = args.first() !in setOf("probe", "flash")
            if (needsSystem && system == null) throw Stop("no_system", "the board does not run CavChat's system")
            when (args.first()) {
                "probe" -> out.emit(board())
                "status" -> out.emit(json("status") { put("status", status()) })
                "flash" -> flash(out)
                "models" -> out.emit(models())
                "install" -> install(out)
                "use" -> {
                    val id = args[1]
                    if (id !in store) throw Stop("install_failed", "$id is not in the store")
                    running = id
                    out.emit(done { put("status", status()) })
                }
                "erase" -> {
                    store.clear()
                    running = null
                    out.emit(done { put("status", status()) })
                }
                "reboot" -> out.emit(done { put("status", status()) })
                "ask" -> ask(out)
                "wifi" -> wifi(out)
                else -> throw Stop("io", "unknown command")
            }
        }

        private suspend fun flash(out: FlowCollector<String>) {
            val total = 1_622_016L
            out.emit(phase("connect")); step()
            if ("--erase-all" in args) {
                out.emit(phase("erase")); step()
                store.clear()
                running = null
            }
            var done = 0L
            while (done < total) {
                done = minOf(total, done + 262_144)
                out.emit(json("progress") { put("phase", "write"); put("done", done); put("total", total) })
                if (pauseFlashAt?.let { done.toFloat() / total >= it } == true) hold()
                step()
            }
            out.emit(phase("verify")); step()
            out.emit(phase("boot")); step()
            system = FIRMWARE
            out.emit(done {
                put("system", buildJsonObject { put("name", "CavChat"); put("firmware", FIRMWARE) })
                put("status", status())
            })
        }

        private suspend fun install(out: FlowCollector<String>) {
            val id = args[1].substringBefore('@')
            val m = catalog.firstOrNull { it.id == id } ?: throw Stop("not_in_catalog", "$id is not in the catalog")
            if ("--erase" in args) {
                out.emit(phase("erase")); step()
                store.clear()
                running = null
            }
            out.emit(phase("plan")); step()
            val total = if (id in store) 0 else m.bytes
            var done = 0L
            val tensors = 47
            while (done < total) {
                done = minOf(total, done + 65_536)
                out.emit(json("progress") {
                    put("phase", "send"); put("done", done); put("total", total)
                    put("tensors_done", (tensors * done / total).toInt()); put("tensors_total", tensors)
                })
                if (pauseInstallAt?.let { done.toFloat() / total >= it } == true) {
                    // holds until a `stop` line (the board goes back to its old model) or a cancel
                    val why = select<String?> {
                        stopLine.onAwait { null }
                        cancelled.onAwait { it }
                    }
                    throw why?.let { stopFor(it) } ?: Stop("cancelled", "stopped; the board runs its old model")
                }
                if (stopLine.isCompleted) throw Stop("cancelled", "stopped; the board runs its old model")
                step()
            }
            out.emit(phase("switch")); step()
            out.emit(phase("boot")); step()
            store += id
            running = id
            out.emit(done {
                put("model", buildJsonObject { put("id", id); put("version", 2); put("manifest", manifest(id)) })
                put("sent_bytes", total); put("seconds", 11.3); put("status", status())
            })
        }

        private suspend fun ask(out: FlowCollector<String>) {
            val id = running ?: throw Stop("io", "no model runs")
            val m = catalog.first { it.id == id }
            // what the model writes after the prompt: as a board does, the prompt is not sent back
            val words = m.story.split(Regex("(?<= )"))
            var n = 0
            var stopped = false
            for (w in words) {
                if (stopLine.isCompleted) {
                    stopped = true
                    break
                }
                out.emit(json("token") { put("text", w) })
                n++
                if (pauseStoryAfter == n) {
                    // holds until the story is stopped (or the run cancelled)
                    val why = select<String?> {
                        stopLine.onAwait { null }
                        cancelled.onAwait { it }
                    }
                    why?.let { throw stopFor(it) }
                    stopped = true
                    break
                }
                step()
            }
            out.emit(done {
                put("tokens", n); put("prompt_tokens", 5); put("first_ms", 470); put("ms", 2093); put("tok_s", 29.6); put("context", 25)
                put("heap", 17_392); put("stopped", stopped); put("finish", if (stopped) "cancel" else "stop")
            })
        }

        private suspend fun wifi(out: FlowCollector<String>) {
            when {
                "--scan" in args -> {
                    val missed = missedOnScan(++scans)
                    out.emit(json("networks") {
                        put("networks", buildJsonArray {
                            // as a real scan: a hidden network has no name, and a network on two access points shows twice
                            listOf(net("Casa", -48, true), net("Casa invitados", -61, true), net("", -70, true), net("Cafe libre", -77, false), net("Casa", -83, true))
                                .filter { it["ssid"].toString().trim('"') !in missed }
                                .forEach { add(it) }
                        })
                    })
                }
                "--ssid" in args -> {
                    val ssid = opt("--ssid")!!
                    out.emit(phase("join"))
                    step()
                    if (input != wifiPassword) {
                        // as the firmware: it forgets the network and turns its own network on
                        joined = null
                        apOn = true
                        throw Stop("wifi_failed", "the board could not join $ssid")
                    }
                    // it restarts into the network, its own network off
                    joined = ssid
                    apOn = false
                    out.emit(done { put("wifi", wifiObject()) })
                }
                "--off" in args -> {
                    // forgets the network: back on its own network
                    joined = null
                    apOn = true
                    out.emit(done { put("wifi", wifiObject()); put("status", status()) })
                }
                "--ap" in args -> {
                    apOn = opt("--ap") == "on"
                    out.emit(done { put("wifi", wifiObject()); put("status", status()) })
                }
            }
        }
    }

    private fun net(ssid: String, rssi: Int, secure: Boolean) = buildJsonObject { put("ssid", ssid); put("rssi", rssi); put("secure", secure) }

    private fun manifest(id: String) = "m-" + id

    private fun board(): String = json("board") {
        put("port", port); put("chip", chip); put("revision", "3.0"); put("flash_size", flashSize); put("psram", false)
        put("mac", "08:b6:1f:c2:11:00")
        put("features", buildJsonArray { add(JsonPrimitive("WiFi")); add(JsonPrimitive("BT")); add(JsonPrimitive("Dual Core")); add(JsonPrimitive("240MHz")) })
        val ok = chip == "esp32" && flashSize >= 4L * 1024 * 1024
        put("supported", ok)
        if (!ok) put("reason", "$chip with ${flashSize / (1024 * 1024)} MB of flash")
        val sys = system
        if (sys == null) {
            put("system", JsonNull)
        } else {
            put("system", buildJsonObject { put("name", "CavChat"); put("firmware", sys) })
            put("status", status())
        }
    }

    private fun status(): JsonObject = buildJsonObject {
        put("firmware", system)
        put("chip", chip)
        val r = running?.let { id -> catalog.firstOrNull { it.id == id } }
        if (r == null) put("model", JsonNull) else put("model", buildJsonObject {
            put("id", manifest(r.id)); put("name", r.id); put("signer", "CavChat"); put("tensors", 47); put("bytes", r.bytes); put("trained_context", 512)
        })
        put("engine", buildJsonObject { put("context", if (r == null) 0 else 25) })
        put("heap", buildJsonObject { put("used", 96_000); put("free", 152_000); put("total", 248_000) })
        put("store", buildJsonObject { put("free", 1_638_400 - store.size * 330_000L); put("tensors", store.size * 47) })
        put("wifi", wifiObject())
        put("job", JsonNull)
        put("busy", false)
    }

    private fun wifiObject() = buildJsonObject {
        val j = joined
        val on = j != null && networkInRange
        val ap = apOn || (j != null && !networkInRange)
        // the firmware's own words: `sta`/`sta+ap` with a saved network, joined or not; the IP is
        // the one that network gave (its own network's is not in `/status`)
        put("mode", if (j != null) (if (ap) "sta+ap" else "sta") else if (ap) "ap" else "off")
        put("ssid", j)
        put("ip", if (on) "192.168.1.37" else null)
        if (on) put("rssi", -52)
        put("ap_on", ap)
        put("ap_ssid", "CavChat-ESP32-1100")
        apPassword?.let { put("ap_password", it) }
        put("hostname", "cavchat-esp32")
    }

    private fun models(): String = json("models") {
        put("running", running?.let(::manifest))
        put("store_free", 1_851_392 - store.size * 372_928L)
        put("ram_budget", 120_000)
        put("store", buildJsonArray {
            store.forEach { id ->
                val c = catalog.first { it.id == id }
                add(buildJsonObject {
                    put("id", id); put("name", id); put("version", 2); put("manifest", manifest(id)); put("bytes", c.bytes)
                    put("whole", true); put("running", id == running)
                })
            }
        })
        put("catalog", buildJsonArray {
            catalog.forEach { c ->
                add(buildJsonObject {
                    put("id", c.id); put("name", c.name); put("description", c.description); put("language", c.language)
                    put("version", 2); put("manifest", manifest(c.id)); put("bytes", c.bytes); put("license", "MIT")
                    put("sample_prompt", c.prompt); put("fits", true); put("context", 25)
                    put("installed", c.id in store); put("update", false)
                })
            }
        })
    }

    private fun phase(p: String) = json("phase") { put("phase", p) }

    private fun done(body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = json("done", body)

    private fun json(event: String, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): String =
        buildJsonObject { put("event", event); body() }.toString()

    companion object {
        const val FIRMWARE = "0.2.1"

        val defaultCatalog = listOf(
            CatalogEntry(
                "quijote-260k", "Quijote 260K", "es", "En un lugar de la Mancha", 329_952,
                ", de cuyo nombre no quiero acordarme, vivía un hidalgo de los de lanza en astillero, adarga antigua y galgo corredor.",
                "A tiny model that writes on in the style of Don Quixote, in Spanish.",
            ),
            CatalogEntry(
                "stories260K", "Stories 260K", "en", "Once upon a time", 1_050_000,
                ", there was a little girl named Lily. She loved to play outside in the park. One day, she saw a big red ball.",
                "A tiny model that writes short children's stories in English.",
            ),
        )
    }
}
