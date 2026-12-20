package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.esp32.BundledEsp32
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tools › ESP32 against a real board, through the real tool. Runs only with `CAVCHAT_ESP32_PORT`
 * (the board's port) and `CAVCHAT_ESP32_DIR` (the tool's dist folder, `<dist>/<commit>`, or a
 * bundle's `esp32/`). It looks at the board, installs the system when it lacks it or has an older
 * one, adds `CAVCHAT_ESP32_MODEL` (default: the first model that fits) when no model runs, writes
 * a story and stops it, and looks for Wi-Fi networks. Nothing of the board's Wi-Fi changes.
 */
class Esp32RealBoardTest {
    private fun say(s: String) = println("    $s")

    private suspend fun Esp32Wizard.until(what: String, timeoutMs: Long = 180_000, ok: (Esp32State) -> Boolean): Esp32State =
        withTimeout(timeoutMs) { state.first { ok(it) || (it.problem != null && it.task == null) } }.also { s ->
            assertNull(s.problem, "$what: ${s.problem}")
        }

    @Test
    fun aRealBoard() {
        val port = System.getenv("CAVCHAT_ESP32_PORT")?.takeIf { it.isNotBlank() } ?: return
        val dist = System.getenv("CAVCHAT_ESP32_DIR")?.takeIf { it.isNotBlank() } ?: return
        val located = assertNotNull(BundledEsp32.locate(env = { if (it == "CAVCHAT_ESP32_DIR") dist else null }, debug = true), "no tool in $dist")
        val spare = Files.createTempDirectory("esp32-real").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            runBlocking {
                val w = Esp32Wizard(BundledEsp32.bundle(located, spare = { spare }), scope)
                w.lookAtPorts()
                w.choosePort(port)
                var s = w.until("probe") { it.board != null && it.task == null }
                val b = s.board!!
                say("board: ${b.chip} rev ${b.revision}, ${b.flashSize} bytes of flash, system ${b.system?.firmware}, app brings ${located.firmwareVersion}")
                assertTrue(b.supported)

                if (s.systemState == SystemState.None || s.systemState == SystemState.Older) {
                    val t0 = System.nanoTime()
                    val fractions = mutableListOf<Float>()
                    w.installSystem()
                    val watch = scope.launch { w.state.collect { st -> (st.task as? Esp32Task.Flashing)?.fraction?.let { f -> fractions += f } } }
                    s = w.until("flash", 300_000) { it.task == null && it.systemState == SystemState.Current && it.catalog != null }
                    watch.cancel()
                    say("system installed in ${(System.nanoTime() - t0) / 1_000_000} ms, ${fractions.size} progress updates")
                } else {
                    s = w.until("models") { it.catalog != null && it.task == null }
                }
                assertTrue(s.systemState == SystemState.Current || s.systemState == SystemState.Newer)
                val catalog = assertNotNull(s.catalog)
                say("catalog: ${catalog.joinToString { "${it.id} (fits ${it.fits}, installed ${it.installed})" }}; running ${s.runningId}")

                if (s.status?.model == null) {
                    val id = System.getenv("CAVCHAT_ESP32_MODEL")?.takeIf { it.isNotBlank() } ?: catalog.first { it.fits }.id
                    w.select(id)
                    val t0 = System.nanoTime()
                    w.installModel()
                    s = w.until("install $id", 300_000) { it.task == null && it.runningId == id }
                    say("$id installed in ${(System.nanoTime() - t0) / 1_000_000} ms")
                }
                assertEquals(Esp32Step.Try, s.step)

                val prompt = s.runningModel?.samplePrompt ?: "Once upon a time"
                w.ask(prompt)
                w.until("story") { (it.story?.text?.length ?: 0) > prompt.length + 20 }
                w.stopStory()
                s = w.until("stop") { it.task == null && it.story?.running == false }
                val story = s.story!!
                say("story: ${story.text.take(200)}")
                say("stats: ${story.stats}")
                assertEquals(true, story.stats?.stopped)
                assertTrue((story.stats?.tokensPerSecond ?: 0.0) > 0.0)

                w.openWifi()
                s = w.until("wifi scan", 60_000) { it.wifi?.networks != null && it.task == null }
                say("networks: ${s.wifi?.networks?.size}; board wifi ${s.status?.wifi?.mode} ${s.status?.wifi?.ssid ?: s.status?.wifi?.apSsid}")
                w.closeWifi()
            }
        } finally {
            scope.cancel()
            spare.deleteRecursively()
        }
    }
}
