package com.bitlakelab.cavchat.tools

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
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
import com.bitlakelab.cavchat.tools.converter.ConversionRun
import com.bitlakelab.cavchat.tools.converter.ConvertPhase
import com.bitlakelab.cavchat.tools.converter.ConvertRequest
import com.bitlakelab.cavchat.tools.converter.ConvertResult
import com.bitlakelab.cavchat.tools.converter.ConvertUpdate
import com.bitlakelab.cavchat.tools.converter.ConverterBackend
import com.bitlakelab.cavchat.tools.converter.ModelConverter
import com.bitlakelab.cavchat.tools.converter.ModelFormat
import com.bitlakelab.cavchat.tools.converter.ModelSource
import com.bitlakelab.cavchat.tools.esp32.Esp32Bundle
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.HostOs
import com.bitlakelab.cavchat.tools.esp32.SimulatedBoard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tools from the sidebar: the Tools page, and a conversion from the pick to the result. */
@OptIn(ExperimentalTestApi::class)
class ToolsUiTest {
    @AfterTest
    fun tearDown() { stopKoin() }

    @Test
    fun convertsAModelFromTheSidebar() = runComposeUiTest {
        System.setProperty("cavchat.dataDir", Files.createTempDirectory("cavchat-tools-ui").toString())
        val backend = UiBackend()
        val converter = ModelConverter(backend, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        initKoin(desktopModule, LaunchOptions(), fakeEngine(), module { single { ToolsSupport(converter) } })
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent { CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() } }

        onNodeWithTag("nav-tools").performClick()
        onNodeWithText("Model converter").assertExists()
        onNodeWithTag("tool-converter-open").performClick()
        onNodeWithTag("converter-drop").assertExists()

        // the system's dialog is out of reach: the pick goes in as a drop would
        converter.pick("/m/gemma-3-1b-it")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("converter-convert").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Gemma3ForCausalLM").assertExists()
        onNodeWithTag("converter-name").performTextReplacement("bad name")
        onNodeWithTag("converter-convert").assertIsNotEnabled()
        onNodeWithTag("converter-name").performTextReplacement("gemma-small")
        onNodeWithTag("converter-type-Q8_0").performScrollTo().performClick()
        onNodeWithTag("converter-convert").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("converter-progress").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Q8_0", backend.requests.single().type)
        assertEquals("gemma-small", backend.requests.single().name)

        backend.updates.trySend(ConvertUpdate.Progress(ConvertPhase.Converting, 0.25f, 1_000_000_000, 340))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("converter-progress").fetchSemanticsNodes().isNotEmpty() && runCatching { onNodeWithText("25%").assertExists() }.isSuccess }
        backend.updates.trySend(
            ConvertUpdate.Finished(
                ConvertResult("gemma-small", 1, "/out", 2_000_000_000, 1_000_000_000, "Q8_0", "cavs-mesh run gemma-small --source /out"),
            ),
        )
        backend.updates.close()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("converter-result").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("cavs-mesh run gemma-small --source /out").assertExists()
        onNodeWithTag("converter-reveal").performScrollTo().performClick()
        assertEquals(listOf("/out"), backend.revealed)
        onNodeWithTag("converter-another").performScrollTo().performClick()
        onNodeWithTag("converter-drop").assertExists()
    }

    @Test
    fun setsUpAnEsp32FromTheSidebar() = runComposeUiTest {
        System.setProperty("cavchat.dataDir", Files.createTempDirectory("cavchat-tools-ui").toString())
        // a blank board; the story holds after a few words until it is stopped
        val board = SimulatedBoard(system = null, stepMs = 5, pauseStoryAfter = 8)
        val wizard = Esp32Wizard(
            Esp32Bundle(board, "/esp32/firmware", "/esp32/models", SimulatedBoard.FIRMWARE, HostOs.Mac),
            CoroutineScope(SupervisorJob() + Dispatchers.Default), pollMs = 200,
        )
        initKoin(desktopModule, LaunchOptions(), fakeEngine(), module { single { ToolsSupport(null, wizard) } })
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent { CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() } }
        // generous: the whole suite in parallel slows the simulated board down
        fun waitFor(tag: String) = waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

        onNodeWithTag("nav-tools").performClick()
        // this build has no converter: its card says so
        onNodeWithText("CAVS Mesh isn't in this build.").assertExists()
        onNodeWithTag("tool-esp32-open").performClick()

        // found on USB, looked at, and the system is the one step to take
        waitFor("esp32-install-system")
        onNodeWithTag("esp32-install-system").performScrollTo().performClick()
        waitFor("esp32-model-quijote-260k")
        assertTrue(board.calls.any { (args, _) -> args.first() == "flash" && "--erase-all" in args })

        onNodeWithTag("esp32-model-stories260K").performScrollTo().performClick()
        onNodeWithTag("esp32-install-model").performScrollTo().performClick()
        waitFor("esp32-write")
        assertEquals("stories260K", board.running)

        onNodeWithTag("esp32-write").performScrollTo().performClick()
        waitFor("esp32-stop")
        waitUntil(timeoutMillis = 30_000) { wizard.state.value.story?.text?.length ?: 0 > 20 }
        onNodeWithTag("esp32-stop").performScrollTo().performClick()
        waitFor("esp32-stats")
        onNodeWithText("stopped", substring = true).assertExists()

        // the board's own network password stays hidden until asked
        onNodeWithTag("esp32-ap-password").performScrollTo()
        onNodeWithText("cavchat-8421").assertDoesNotExist()
        onNodeWithTag("esp32-ap-password-reveal").performClick()
        onNodeWithText("cavchat-8421").assertExists()

        // Wi-Fi: scan, pick, join; the password goes to the tool's stdin
        onNodeWithTag("esp32-wifi").performScrollTo().performClick()
        waitFor("esp32-network-Casa")
        onNodeWithTag("esp32-network-Casa").performClick()
        onNodeWithTag("esp32-wifi-password").performTextReplacement("secret")
        onNodeWithTag("esp32-wifi-join").performClick()
        waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi == null }
        assertEquals("Casa", board.joined)
        assertEquals("secret", board.calls.last { (args, _) -> "--ssid" in args }.second)
        // on it (the firmware says `sta`): the board's details say where it is
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("On Casa · 192.168.1.37").fetchSemanticsNodes().isNotEmpty() }

        // a network typed by hand: a hidden one, or one the looks keep missing
        onNodeWithTag("esp32-wifi").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi?.networks != null && wizard.state.value.task == null }
        onNodeWithText("It's on Casa now.", substring = true).assertExists()
        onNodeWithText("Forget Casa").assertExists()
        onNodeWithTag("esp32-network-other").performScrollTo().performClick()
        onNodeWithTag("esp32-wifi-join").assertIsNotEnabled()
        onNodeWithTag("esp32-wifi-name").performTextReplacement("Oculta")
        onNodeWithTag("esp32-wifi-password").performTextReplacement("secret")
        onNodeWithTag("esp32-wifi-join").performClick()
        waitUntil(timeoutMillis = 10_000) { wizard.state.value.wifi == null }
        assertEquals("Oculta", board.joined)
        // the screen looks at the ports now and then: those calls can come after it
        assertEquals(listOf("wifi", "--json", "--port", board.port, "--ssid", "Oculta", "--password-stdin"), board.calls.last { it.first.first() != "ports" }.first)
    }

    private class UiBackend : ConverterBackend {
        val requests = mutableListOf<ConvertRequest>()
        val revealed = mutableListOf<String>()
        val updates = Channel<ConvertUpdate>(Channel.UNLIMITED)

        override suspend fun inspect(path: String) =
            ModelSource(path, "gemma-3-1b-it", true, ModelFormat.HuggingFace, 2_000_000_000, "Gemma3ForCausalLM", "BF16")
        override fun destination() = "/out"
        override fun rememberDestination(path: String) = Unit
        override fun repositoryIn(folder: String) = folder
        override fun reveal(path: String) { revealed += path }
        override fun chooseModel(folder: Boolean): String? = null
        override fun chooseTokenizer(): String? = null
        override fun chooseDestination(current: String): String? = null
        override fun start(request: ConvertRequest): ConversionRun {
            requests += request
            return object : ConversionRun {
                override val updates = this@UiBackend.updates.consumeAsFlow()
                override fun cancel() = Unit
            }
        }
    }
}
