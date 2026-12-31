package com.bitlakelab.cavchat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.engine.LinkAsk
import com.bitlakelab.cavchat.engine.LinkReport
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeInfo
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.platform.desktopModule
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Adding a model from a link in the model picker. */
@OptIn(ExperimentalTestApi::class)
class AddModelUiTest {
    @AfterTest
    fun tearDown() { stopKoin() }

    private class Runtime(private val links: Boolean) : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
        override suspend fun runtimeInfo() = RuntimeInfo(if (links) setOf(RuntimeInfo.SOURCES, RuntimeInfo.LINKS) else setOf(RuntimeInfo.SOURCES), importer = 2)
        override suspend fun resolveLink(ask: LinkAsk) = LinkReport.parse(if ("bart" in ask.url) LinkReports.BAD else LinkReports.GOOD)
    }

    private fun ComposeUiTest.exists(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.shown(text: String) = onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(tag: String) = waitUntil(timeoutMillis = 10_000) { exists(tag) }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("CAVCHAT_SHOTS")?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        val layers = onAllNodes(isRoot()).fetchSemanticsNodes().indices.map { onAllNodes(isRoot())[it].captureToImage().toAwtImage() }
        val out = java.awt.image.BufferedImage(layers[0].width, layers[0].height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { layers.forEach { drawImage(it, 0, 0, null) }; dispose() }
        ImageIO.write(out, "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    private fun ComposeUiTest.openPicker(links: Boolean) {
        System.setProperty("cavchat.dataDir", Files.createTempDirectory("cavchat-add-model").toString())
        initKoin(desktopModule, LaunchOptions(), fakeEngine(Runtime(links)))
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent { CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() } }
        await("model-selector")
        onNodeWithTag("model-selector").performClick()
        await("model-picker-close")
    }

    @Test
    fun aRefusalIsToldAndAGoodLinkInstalls() = runComposeUiTest {
        openPicker(links = true)
        await("add-model")
        shot("add-model-picker")
        onNodeWithTag("add-model").performClick()
        await("add-model-link")
        onNodeWithTag("add-model-link").performTextInput("https://huggingface.co/facebook/bart-base")
        onNodeWithTag("add-model-check").performClick()
        await("add-model-refused")
        assertTrue(shown("model_type 'bart' is not one this version runs"))
        assertFalse(exists("add-model-install"))
        shot("add-model-refused")

        onNodeWithTag("add-model-suggestion").performClick()
        await("add-model-found")
        assertTrue(shown("Licence: apache-2.0"))
        shot("add-model-found")
        onNodeWithTag("add-model-install").performClick()
        val manager = KoinPlatform.getKoin().get<ModelManager>()
        waitUntil(timeoutMillis = 10_000) { manager.isInstalled("hf-qwen3") }
        waitUntil(timeoutMillis = 5_000) { shown("Qwen3 0.6B") }
        assertFalse(exists("add-model-dialog"))
        shot("add-model-installed")
    }

    @Test
    fun aRuntimeWithoutLinksDoesNotOfferThem() = runComposeUiTest {
        openPicker(links = false)
        waitForIdle()
        assertFalse(exists("add-model"))
    }
}
