package com.bitlakelab.cavchat.tools

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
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
