package com.bitlakelab.cavchat.tools

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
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
import com.bitlakelab.cavchat.tools.esp32.Esp32Task
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.SystemState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Tools › ESP32 on a real board, clicked through the app's screens with the real tool (see
 * [RealEsp32]): install the system when the board lacks it, add [RealEsp32.model], write a story
 * and stop it, look for Wi-Fi networks and, with `CAVCHAT_ESP32_WIFI_SSID` (and
 * `CAVCHAT_ESP32_WIFI_PASSWORD`), join that network through the Wi-Fi sheet when the board sees
 * it: the board is then left on it. With `CAVCHAT_ESP32_SHOTS=<dir>` it saves a picture of each
 * state there (1800 × 1230, the snapshot tool's density); the list of networks around is not
 * pictured.
 */
@OptIn(ExperimentalTestApi::class)
class Esp32RealUiTest {
    @AfterTest
    fun tearDown() { stopKoin() }

    @Test
    fun aRealBoardFromTheScreens() {
        if (!RealEsp32.enabled) return
        // a blank board takes more than runTest's default minute; read as runTest first loads, so
        // it holds when this test runs alone, as a real board's tests do
        System.setProperty("kotlinx.coroutines.test.default_timeout", "15m")
        val say = RealEsp32::say
        val shots = System.getenv("CAVCHAT_ESP32_SHOTS")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
        val spare = Files.createTempDirectory("esp32-real-ui").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val calls = mutableListOf<List<String>>()
        val bundle = RealEsp32.bundle(spare, calls)
        if (RealEsp32.blank) runBlocking { RealEsp32.eraseFlash(bundle) }
        val wizard = Esp32Wizard(bundle, scope)
        System.setProperty("cavchat.dataDir", Files.createTempDirectory("cavchat-esp32-ui").toString())
        initKoin(desktopModule, LaunchOptions(), fakeEngine(), module { single { ToolsSupport(null, wizard) } })
        try {
            runDesktopComposeUiTest(width = 1800, height = 1230, testTimeout = 15.minutes) {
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
                // the window, or one node of it (a dialog is a root of its own, apart from the window's)
                fun shot(name: String, tag: String? = null) {
                    val dir = shots ?: return
                    waitForIdle()
                    val node = if (tag == null) onRoot() else onNodeWithTag(tag)
                    ImageIO.write(node.captureToImage().toAwtImage(), "png", File(dir, "esp32-real-$name.png"))
                    say("picture: $name")
                }
                fun waitState(what: String, timeoutMs: Long = 240_000, ok: (com.bitlakelab.cavchat.tools.esp32.Esp32State) -> Boolean) {
                    val t0 = System.nanoTime()
                    waitUntil(timeoutMillis = timeoutMs) { wizard.state.value.let { ok(it) || (it.problem != null && it.task == null) } }
                    assertNull(wizard.state.value.problem, "$what: ${wizard.state.value.problem}")
                    say("$what: ${RealEsp32.ms(t0)} ms")
                }
                fun has(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

                onNodeWithTag("nav-tools").performClick()
                onNodeWithTag("tool-esp32-open").performClick()
                waitState("found", 30_000) { it.port != null }
                assertEquals(RealEsp32.port, wizard.state.value.port)
                if (wizard.state.value.task is Esp32Task.Probing) shot("1-looking")
                waitState("looked at") { it.board != null && it.task == null }

                val st = wizard.state.value
                if (st.systemState == SystemState.None || st.systemState == SystemState.Older) {
                    shot("2-no-system")
                    onNodeWithTag("esp32-install-system").performScrollTo().performClick()
                    waitState("writing the system") { ((it.task as? Esp32Task.Flashing)?.fraction ?: 0f) > 0.35f }
                    shot("3-flashing")
                    waitState("system installed", 300_000) { it.task == null && it.catalog != null }
                }
                if (wizard.state.value.runningId != RealEsp32.model) {
                    if (wizard.state.value.status?.model != null) wizard.changeModel()
                    waitUntil(timeoutMillis = 10_000) { has("esp32-model-${RealEsp32.model}") }
                    onNodeWithTag("esp32-model-${RealEsp32.model}").performScrollTo().performClick()
                    shot("4-add-a-model")
                    onNodeWithTag("esp32-install-model").performScrollTo().performClick()
                    waitState("sending the model", 120_000) { ((it.task as? Esp32Task.Installing)?.fraction ?: 0f) > 0.3f || (it.task == null && it.runningId == RealEsp32.model) }
                    if (wizard.state.value.task is Esp32Task.Installing) shot("5-installing")
                    waitState("model installed", 300_000) { it.task == null && it.runningId == RealEsp32.model }
                }
                waitUntil(timeoutMillis = 10_000) { has("esp32-write") }
                shot("6-ready")

                // a story to its end: up to the most it writes (96 tokens on firmware 0.2.1, a few seconds)
                onNodeWithTag("esp32-write").performScrollTo().performClick()
                waitState("a story", 60_000) { it.task == null && it.story?.stats != null }
                waitUntil(timeoutMillis = 10_000) { has("esp32-stats") }
                say("story: ${wizard.state.value.story}")
                assertContains(listOf("length", "stop"), wizard.state.value.story?.stats?.finish)
                onNodeWithTag("esp32-story").performScrollTo()
                shot("7-story")
                // and one stopped at its first word
                onNodeWithTag("esp32-write").performScrollTo().performClick()
                waitUntil(timeoutMillis = 30_000) { has("esp32-stop") }
                onNodeWithTag("esp32-stop").performScrollTo().performClick()
                waitState("stopped", 30_000) { it.task == null && it.story?.stats != null }
                say("stopped: ${wizard.state.value.story}")
                assertEquals(true, wizard.state.value.story?.stats?.stopped)
                shot("8-story-stopped")

                onNodeWithTag("esp32-wifi").performScrollTo().performClick()
                // the sheet while it looks: the networks around are not in the picture
                waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi?.scanning == true }
                shot("9-wifi-sheet", tag = "esp32-wifi-sheet")
                waitState("wifi scan", 60_000) { it.wifi?.networks != null && it.task == null }
                val networks = wizard.state.value.wifi?.networks.orEmpty()
                say("networks: ${networks.size}")
                val ssid = RealEsp32.wifiSsid
                val before = wizard.state.value.status?.wifi
                val password = RealEsp32.wifiPassword
                when {
                    ssid == null -> {
                        onNodeWithTag("esp32-wifi-close").performClick()
                        waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi == null }
                        assertFalse(calls.any { "--ssid" in it }, "no network is joined")
                    }
                    before?.onNetwork == true && before.ssid == ssid -> {
                        // already on it: the sheet and the details say so, nothing to join
                        say("already on $ssid: ${before.mode}, ip ${before.ip}, its own network on ${before.apOn}")
                        onNodeWithText("It's on $ssid now.", substring = true).assertExists()
                        onNodeWithText("Forget $ssid").assertExists()
                        onNodeWithTag("esp32-wifi-close").performClick()
                        waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi == null }
                        assertNotNull(before.ip)
                        waitUntil(timeoutMillis = 10_000) { has("esp32-details") }
                        onNodeWithText("On $ssid · ${before.ip}", substring = true).performScrollTo()
                        shot("10-on-wifi")
                    }
                    else -> {
                        val seen = networks.firstOrNull { it.ssid == ssid }
                        if (seen != null) {
                            say("$ssid seen: rssi ${seen.rssi}, secure ${seen.secure}")
                            onNodeWithTag("esp32-network-$ssid").performClick()
                            if (seen.secure) onNodeWithTag("esp32-wifi-password").performTextReplacement(password)
                        } else {
                            // scans miss networks: typed by hand, once
                            val like = networks.map { it.ssid }.filter { it.startsWith(ssid.substringBefore(' ')) }
                            say("$ssid is not in this look (alike: $like): typed by hand")
                            onNodeWithTag("esp32-network-other").performScrollTo().performClick()
                            onNodeWithTag("esp32-wifi-name").performTextReplacement(ssid)
                            if (password.isNotEmpty()) onNodeWithTag("esp32-wifi-password").performTextReplacement(password)
                        }
                        onNodeWithTag("esp32-wifi-join").performClick()
                        waitUntil(timeoutMillis = 120_000) { wizard.state.value.let { it.task == null && (it.wifi == null || it.wifi.error != null) } }
                        val after = wizard.state.value
                        val joined = after.wifi == null
                        val now = after.status?.wifi
                        say("join $ssid: ${if (joined) "joined" else "failed: ${after.wifi?.error}"}; board wifi ${now?.mode}, ip ${now?.ip}, its own network on ${now?.apOn}")
                        // the password went to stdin only
                        assertTrue(calls.filter { "--ssid" in it }.none { args -> password.isNotEmpty() && args.any { password in it } })
                        if (joined) {
                            assertTrue(now?.onNetwork == true, "on a network: ${now?.mode}")
                            assertEquals(ssid, now?.ssid)
                            assertNotNull(now?.ip)
                            onNodeWithText("On $ssid · ${now?.ip}", substring = true).performScrollTo()
                            shot("10-on-wifi")
                        } else {
                            onNodeWithTag("esp32-wifi-close").performClick()
                        }
                    }
                }
                say("commands: ${calls.map { it.first() }.filter { it != "ports" }}")
            }
        } finally {
            scope.cancel()
            spare.deleteRecursively()
        }
    }
}
