package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.esp32.BundledEsp32
import com.bitlakelab.cavchat.tools.esp32.Esp32Bundle
import com.bitlakelab.cavchat.tools.esp32.Esp32Json
import com.bitlakelab.cavchat.tools.esp32.Esp32Run
import com.bitlakelab.cavchat.tools.esp32.Esp32Runner
import com.bitlakelab.cavchat.tools.esp32.Esp32State
import com.bitlakelab.cavchat.tools.esp32.Esp32Step
import com.bitlakelab.cavchat.tools.esp32.Esp32Task
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.SystemState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A real board for the ESP32 tests: `CAVCHAT_ESP32_PORT` (its port) and `CAVCHAT_ESP32_DIR` (the
 * tool's dist folder, `<dist>/<commit>`, or a bundle's `esp32/`). `CAVCHAT_ESP32_BLANK=1` first
 * empties the whole flash (`erase-flash --yes`), so the run starts from a board as it is bought.
 */
internal object RealEsp32 {
    val port: String? = System.getenv("CAVCHAT_ESP32_PORT")?.takeIf { it.isNotBlank() }
    private val dist: String? = System.getenv("CAVCHAT_ESP32_DIR")?.takeIf { it.isNotBlank() }
    val blank: Boolean = System.getenv("CAVCHAT_ESP32_BLANK") == "1"
    val enabled: Boolean get() = port != null && dist != null

    /**
     * A network for the UI test to join through the Wi-Fi sheet (`CAVCHAT_ESP32_WIFI_SSID`,
     * `CAVCHAT_ESP32_WIFI_PASSWORD`): the password goes only to the tool's stdin, never to the output.
     */
    val wifiSsid: String? = System.getenv("CAVCHAT_ESP32_WIFI_SSID")?.takeIf { it.isNotBlank() }
    val wifiPassword: String = System.getenv("CAVCHAT_ESP32_WIFI_PASSWORD").orEmpty()

    /** The model the run leaves running. */
    val model: String = System.getenv("CAVCHAT_ESP32_MODEL")?.takeIf { it.isNotBlank() } ?: "quijote-260k"

    fun located(): BundledEsp32.Located =
        assertNotNull(BundledEsp32.locate(env = { if (it == "CAVCHAT_ESP32_DIR") dist else null }, debug = true), "no tool in $dist")

    /**
     * The real bundle, its runner recording every command's arguments and saying when a line goes
     * to a command's stdin (after how many of its stdout lines).
     */
    fun bundle(spare: File, calls: MutableList<List<String>>): Esp32Bundle {
        val real = BundledEsp32.bundle(located(), spare = { spare })
        val recording = Esp32Runner { args, input ->
            synchronized(calls) { calls += args }
            val run = real.runner.start(args, input)
            val t0 = System.nanoTime()
            var seen = 0
            object : Esp32Run by run {
                override val stdout = run.stdout.onEach { seen++ }
                override fun send(line: String) {
                    say("${args.first()}: \"$line\" to stdin at ${ms(t0)} ms, after $seen lines")
                    run.send(line)
                }
            }
        }
        return Esp32Bundle(recording, real.firmwareDir, real.hubDir, real.firmwareVersion, real.host)
    }

    /** `erase-flash --yes`: the board then runs nothing. */
    suspend fun eraseFlash(bundle: Esp32Bundle) {
        val t0 = System.nanoTime()
        val run = bundle.runner.start(listOf("erase-flash", "--yes", "--json", "--port", port!!), null)
        val events = withTimeout(180_000) { run.stdout.mapNotNull(Esp32Json::parse).toList() }
        assertEquals(0, run.exitCode(), "erase-flash: $events\n${run.details()}")
        say("erase-flash: ${ms(t0)} ms")
    }

    fun say(s: String) = println("    $s")

    fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000
}

/**
 * Tools › ESP32 against a real board, through the real tool and the app's own runner and state
 * machine (see [RealEsp32]). It looks at the board, installs the system when it lacks it (with
 * `--erase-all`) or has an older one, adds [RealEsp32.model] when another one or none runs
 * (`--erase` on an empty store), writes a story and stops it, and looks for Wi-Fi networks. The
 * board's Wi-Fi is left as it was: no network is joined (the UI test joins one, when asked).
 */
class Esp32RealBoardTest {
    private suspend fun Esp32Wizard.until(what: String, timeoutMs: Long = 180_000, ok: (Esp32State) -> Boolean): Esp32State =
        withTimeout(timeoutMs) { state.first { ok(it) || (it.problem != null && it.task == null) } }.also { s ->
            assertNull(s.problem, "$what: ${s.problem}")
        }

    @Test
    fun aRealBoard() {
        if (!RealEsp32.enabled) return
        val port = RealEsp32.port!!
        val say = RealEsp32::say
        val spare = Files.createTempDirectory("esp32-real").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val calls = mutableListOf<List<String>>()
        try {
            runBlocking {
                val bundle = RealEsp32.bundle(spare, calls)
                say("tool ${RealEsp32.located().tool}, firmware ${bundle.firmwareVersion}")
                if (RealEsp32.blank) RealEsp32.eraseFlash(bundle)
                val w = Esp32Wizard(bundle, scope)

                var t0 = System.nanoTime()
                w.lookAtPorts()
                assertEquals(port, w.state.value.port, "the likely port: ${w.state.value.ports}")
                var s = w.until("probe") { it.board != null && it.task == null }
                val b = s.board!!
                say("probe (and models): ${RealEsp32.ms(t0)} ms; ${b.chip} rev ${b.revision}, ${b.flashSize} bytes of flash, system ${b.system?.firmware}")
                assertTrue(b.supported)
                val wifiBefore = s.status?.wifi
                if (RealEsp32.blank) {
                    assertEquals(SystemState.None, s.systemState)
                    assertEquals(Esp32Step.System, s.step)
                }

                if (s.systemState == SystemState.None || s.systemState == SystemState.Older) {
                    val eraseAll = s.systemState == SystemState.None
                    t0 = System.nanoTime()
                    val phases = mutableListOf<String>()
                    var progress = 0
                    w.installSystem()
                    val watch = scope.launch {
                        w.state.collect { st ->
                            (st.task as? Esp32Task.Flashing)?.let { f ->
                                if (phases.lastOrNull() != f.phase) phases += f.phase
                                if (f.fraction != null) progress++
                            }
                        }
                    }
                    s = w.until("flash", 300_000) { it.task == null && it.systemState == SystemState.Current && it.catalog != null }
                    watch.cancel()
                    say("flash${if (eraseAll) " --erase-all" else ""} (and models): ${RealEsp32.ms(t0)} ms, phases $phases, $progress progress updates")
                    assertEquals(eraseAll, "--erase-all" in calls.first { it.first() == "flash" })
                    assertContains(phases, "write")
                } else {
                    s = w.until("models") { it.catalog != null && it.task == null }
                }
                assertTrue(s.systemState == SystemState.Current || s.systemState == SystemState.Newer)
                val catalog = assertNotNull(s.catalog)
                say("catalog: ${catalog.joinToString { "${it.id} v${it.version} (fits ${it.fits}, installed ${it.installed}, context ${it.context})" }}; running ${s.runningId}")

                if (s.runningId != RealEsp32.model) {
                    val erase = s.store.isEmpty()
                    if (s.status?.model != null) w.changeModel()
                    w.select(RealEsp32.model)
                    t0 = System.nanoTime()
                    var parts = 0
                    val watch = scope.launch { w.state.collect { st -> (st.task as? Esp32Task.Installing)?.tensorsDone?.let { parts = maxOf(parts, it) } } }
                    w.installModel()
                    s = w.until("install ${RealEsp32.model}", 300_000) { it.task == null && it.runningId == RealEsp32.model && !it.changingModel }
                    watch.cancel()
                    val args = calls.last { it.first() == "install" || it.first() == "use" }
                    say("${args.first()} ${RealEsp32.model}${if ("--erase" in args) " --erase" else ""} (and models): ${RealEsp32.ms(t0)} ms, $parts parts seen")
                    if (args.first() == "install") assertEquals(erase, "--erase" in args)
                }
                assertEquals(Esp32Step.Try, s.step)
                assertEquals(RealEsp32.model, s.runningId)

                // a story to its end: up to the most it writes (96 tokens on firmware 0.2.1), or the model's end
                val prompt = s.runningModel?.samplePrompt ?: "Once upon a time"
                t0 = System.nanoTime()
                w.ask(prompt)
                s = w.until("story") { it.task == null && it.story?.running == false }
                say("ask: ${RealEsp32.ms(t0)} ms; \"${s.story?.text}\"; ${s.story?.stats}")
                assertContains(listOf("length", "stop"), s.story?.stats?.finish)
                assertTrue((s.story?.stats?.tokensPerSecond ?: 0.0) > 0.0)

                // and one stopped at its first word (a stop lands within a few tokens)
                t0 = System.nanoTime()
                val before = s.story
                w.ask(prompt)
                w.until("first word") { st -> st.story.let { it != null && it !== before && (it.text.isNotEmpty() || !it.running) } }
                w.stopStory()
                s = w.until("stop") { it.task == null && it.story?.running == false }
                val story = s.story!!
                say("ask + stop: ${RealEsp32.ms(t0)} ms; \"${story.text}\"; ${story.stats}")
                assertEquals(true, story.stats?.stopped)
                assertEquals("cancel", story.stats?.finish)

                t0 = System.nanoTime()
                w.openWifi()
                s = w.until("wifi scan", 60_000) { it.wifi?.networks != null && it.task == null }
                say("wifi --scan: ${RealEsp32.ms(t0)} ms, ${s.wifi?.networks?.size} networks; board ${s.status?.wifi?.mode}, its own network ${s.status?.wifi?.apSsid} on ${s.status?.wifi?.apOn}")
                assertNull(s.wifi?.error)
                w.closeWifi()
                assertFalse(calls.any { "--ssid" in it }, "no network is joined")

                // the board as it is left
                w.probe()
                s = w.until("probe again") { it.task == null && it.catalog != null }
                say("left: system ${s.system?.firmware}, model ${s.runningId}, wifi ${s.status?.wifi?.mode}, AP on ${s.status?.wifi?.apOn}, network ${s.status?.wifi?.ssid}")
                assertEquals(RealEsp32.model, s.runningId)
                if (wifiBefore != null) assertEquals(wifiBefore.ssid, s.status?.wifi?.ssid)
                if (RealEsp32.blank) assertEquals(true, s.status?.wifi?.apOn)
                say("commands: ${calls.map { it.first() }}")
            }
        } finally {
            scope.cancel()
            spare.deleteRecursively()
        }
    }
}
