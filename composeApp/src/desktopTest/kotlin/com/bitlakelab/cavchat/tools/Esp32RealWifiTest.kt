package com.bitlakelab.cavchat.tools

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.App
import com.bitlakelab.cavchat.LaunchOptions
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.fakeEngine
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.tools.esp32.Esp32State
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.WifiMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Tools › ESP32's Wi-Fi on a real board, through the app's screens, with a spare network the
 * test can switch off and on (a phone's or a computer's hotspot):
 * - `CAVCHAT_ESP32_SPARE_SSID`, `CAVCHAT_ESP32_SPARE_PASSWORD`: the spare network;
 * - `CAVCHAT_ESP32_SPARE_DOWN`, `CAVCHAT_ESP32_SPARE_UP`: shell commands that switch it off and on;
 * - `CAVCHAT_ESP32_WIFI_SSID`, `CAVCHAT_ESP32_WIFI_PASSWORD`: the network the board is left on.
 *
 * It types the spare network's name under "Other network…" with a wrong password (the board
 * cannot join, forgets it and is back on its own network), then with the right one; switches the
 * spare network off until the board says it is trying to join it, and on until it is back on it;
 * and joins the network it is left on. The board needs our system and a model (the UI test puts
 * them there). Passwords go only to the tool's stdin. With `CAVCHAT_ESP32_SHOTS=<dir>` it saves a
 * picture of each state there.
 */
@OptIn(ExperimentalTestApi::class)
class Esp32RealWifiTest {
    private val spareSsid = System.getenv("CAVCHAT_ESP32_SPARE_SSID")?.takeIf { it.isNotBlank() }
    private val sparePassword = System.getenv("CAVCHAT_ESP32_SPARE_PASSWORD").orEmpty()
    private val spareDown = System.getenv("CAVCHAT_ESP32_SPARE_DOWN")?.takeIf { it.isNotBlank() }
    private val spareUp = System.getenv("CAVCHAT_ESP32_SPARE_UP")?.takeIf { it.isNotBlank() }

    @AfterTest
    fun tearDown() { stopKoin() }

    private fun sh(command: String) {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(120, TimeUnit.SECONDS), "$command: still running")
        assertEquals(0, p.exitValue(), "$command: $out")
    }

    @Test
    fun wifiThroughTheScreens() {
        if (!RealEsp32.enabled || spareSsid == null || spareDown == null || spareUp == null || RealEsp32.wifiSsid == null) return
        // several minutes: read as runTest first loads, so it holds when this test runs alone
        System.setProperty("kotlinx.coroutines.test.default_timeout", "20m")
        val spare = spareSsid
        val home = RealEsp32.wifiSsid
        val say = RealEsp32::say
        val shots = System.getenv("CAVCHAT_ESP32_SHOTS")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
        val tmp = Files.createTempDirectory("esp32-real-wifi").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val calls = mutableListOf<List<String>>()
        val wizard = Esp32Wizard(RealEsp32.bundle(tmp, calls), scope)
        val secrets = listOf(sparePassword, RealEsp32.wifiPassword, "not-the-password").filter { it.isNotEmpty() }
        System.setProperty("cavchat.dataDir", Files.createTempDirectory("cavchat-esp32-wifi").toString())
        initKoin(desktopModule, LaunchOptions(), fakeEngine(), module { single { ToolsSupport(null, wizard) } })
        try {
            runDesktopComposeUiTest(width = 1800, height = 1230, testTimeout = 20.minutes) {
                val owner = object : ViewModelStoreOwner, LifecycleOwner {
                    override val viewModelStore = ViewModelStore()
                    val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
                    override val lifecycle: Lifecycle get() = registry
                }
                setContent {
                    CompositionLocalProvider(
                        LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner, LocalDensity provides Density(1.5f),
                    ) { App() }
                }
                fun shot(name: String, tag: String? = null) {
                    val dir = shots ?: return
                    waitForIdle()
                    val node = if (tag == null) onRoot() else onNodeWithTag(tag)
                    ImageIO.write(node.captureToImage().toAwtImage(), "png", File(dir, "esp32-wifi-$name.png"))
                    say("picture: $name")
                }
                fun has(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                fun idle(what: String, timeoutMs: Long = 120_000, ok: (Esp32State) -> Boolean = { true }) {
                    val t0 = System.nanoTime()
                    waitUntil(timeoutMillis = timeoutMs) { wizard.state.value.let { it.task == null && (ok(it) || it.problem != null) } }
                    assertNull(wizard.state.value.problem, "$what: ${wizard.state.value.problem}")
                    say("$what: ${RealEsp32.ms(t0)} ms")
                }
                fun wifi() = wizard.state.value.status?.wifi
                // reads the board again, as opening the screen does, until [ok] or [timeoutMs]
                fun lookUntil(what: String, timeoutMs: Long, ok: (Esp32State) -> Boolean) {
                    val t0 = System.nanoTime()
                    while (true) {
                        wizard.probe()
                        idle("look") { it.board != null }
                        val w = wifi()
                        say("  ${RealEsp32.ms(t0) / 1000} s: ${w?.mode} ssid ${w?.ssid} ip ${w?.ip} own network ${w?.apOn}")
                        if (ok(wizard.state.value)) break
                        assertTrue(RealEsp32.ms(t0) < timeoutMs, "$what: not after $timeoutMs ms")
                        Thread.sleep(15_000)
                    }
                    say("$what: ${RealEsp32.ms(t0)} ms")
                }
                fun openSheet() {
                    onNodeWithTag("esp32-wifi").performScrollTo().performClick()
                    idle("wifi scan", 60_000) { it.wifi?.networks != null }
                }
                fun typeAndJoin(ssid: String, password: String) {
                    // still open after a failed join: a second click would fold it
                    if (!has("esp32-wifi-name")) {
                        onNodeWithTag("esp32-network-other").performScrollTo().performClick()
                        // the sheet brings what opened under it into view
                        waitForIdle()
                        onNodeWithTag("esp32-wifi-join").assertIsDisplayed()
                    }
                    onNodeWithTag("esp32-wifi-name").performTextReplacement(ssid)
                    onNodeWithTag("esp32-wifi-password").performTextReplacement(password)
                    shot(if (password == sparePassword) "typed-right" else "typed-wrong", tag = "esp32-wifi-sheet")
                    onNodeWithTag("esp32-wifi-join").performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi?.joining == ssid }
                    shot("joining-$ssid".lowercase().replace(Regex("[^a-z0-9-]"), "-"), tag = "esp32-wifi-sheet")
                    waitUntil(timeoutMillis = 180_000) { wizard.state.value.let { it.task == null && (it.wifi == null || it.wifi.error != null) } }
                }

                onNodeWithTag("nav-tools").performClick()
                onNodeWithTag("tool-esp32-open").performClick()
                waitUntil(timeoutMillis = 30_000) { wizard.state.value.port != null }
                idle("looked at", 60_000) { it.board != null }
                assertNotNull(wizard.state.value.status?.model, "the board runs no model: run Esp32RealUiTest first")
                say("start: ${wifi()?.mode} ${wifi()?.ssid} ${wifi()?.ip}")

                // 1. typed by hand, with a wrong password: it cannot join and says so
                openSheet()
                say("$spare in the look: ${wizard.state.value.wifi?.networks?.any { it.ssid == spare }}")
                typeAndJoin(spare, "not-the-password")
                val failed = wizard.state.value
                say("wrong password: ${failed.wifi?.error}; board ${failed.status?.wifi?.mode} own network ${failed.status?.wifi?.apOn}")
                assertNotNull(failed.wifi?.error, "a wrong password joined")
                // seen without scrolling: the sheet is back at its top after a join
                onNodeWithTag("esp32-wifi-error").assertIsDisplayed()
                shot("1-wrong-password", tag = "esp32-wifi-sheet")
                assertTrue(failed.status?.wifi?.mode == WifiMode.Own, "after a failed join: ${failed.status?.wifi}")

                // 2. typed by hand, the right password
                typeAndJoin(spare, sparePassword)
                assertNull(wizard.state.value.wifi, "join $spare: ${wizard.state.value.wifi?.error}")
                assertTrue(wifi()?.onNetwork == true && wifi()?.ssid == spare, "on $spare: ${wifi()}")
                onNodeWithText("On $spare · ${wifi()?.ip}", substring = true).performScrollTo()
                shot("2-on-spare")

                // 3. the spare network goes: the board keeps trying, then turns its own network on
                sh(spareDown)
                say("$spare switched off")
                lookUntil("trying to join", 240_000) { it.status?.wifi?.trying == true }
                onNodeWithText("Trying to join $spare", substring = true).performScrollTo()
                shot("3-trying")
                lookUntil("its own network on, while trying", 240_000) { it.status?.wifi?.let { w -> w.trying && w.apOn == true } == true }
                onNodeWithText("Trying to join $spare. Its own network", substring = true).performScrollTo()
                shot("4-trying-own-network-on")
                openSheet()
                onNodeWithText("It's trying to join $spare, with its own network on meanwhile.", substring = true).assertExists()
                onNodeWithText("Forget $spare").assertExists()
                shot("5-trying-sheet", tag = "esp32-wifi-sheet")
                onNodeWithTag("esp32-wifi-close").performClick()
                waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi == null }

                // 4. back: it joins again by itself
                sh(spareUp)
                say("$spare switched on")
                lookUntil("back on $spare", 300_000) { it.status?.wifi?.let { w -> w.onNetwork && w.ssid == spare } == true }
                shot("6-back-on-spare")

                // 5. the network it is left on, from the list when the board sees it
                openSheet()
                val seen = wizard.state.value.wifi?.networks?.firstOrNull { it.ssid == home }
                if (seen != null) {
                    onNodeWithTag("esp32-network-$home").performScrollTo().performClick()
                    if (seen.secure) onNodeWithTag("esp32-wifi-password").performScrollTo().performTextReplacement(RealEsp32.wifiPassword)
                    onNodeWithTag("esp32-wifi-join").performScrollTo().performClick()
                    waitUntil(timeoutMillis = 180_000) { wizard.state.value.let { it.task == null && (it.wifi == null || it.wifi.error != null) } }
                } else {
                    typeAndJoin(home, RealEsp32.wifiPassword)
                }
                assertNull(wizard.state.value.wifi, "join $home: ${wizard.state.value.wifi?.error}")
                assertTrue(wifi()?.onNetwork == true && wifi()?.ssid == home, "on $home: ${wifi()}")
                say("left on $home · ${wifi()?.ip}")
                onNodeWithText("On $home · ${wifi()?.ip}", substring = true).performScrollTo()
                shot("7-home")

                // no password in any command's arguments
                assertTrue(calls.none { args -> args.any { a -> secrets.any { it in a } } }, "a password in a command's arguments")
                say("commands: ${calls.map { it.first() }.filter { it != "ports" }}")
            }
        } finally {
            scope.cancel()
            tmp.deleteRecursively()
        }
    }
}
