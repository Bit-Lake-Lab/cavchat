package com.bitlakelab.cavchat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.SettingsRepository
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The model picker in the real app, on a small unified catalog and the tests' fake runtime:
 * search, filters, favourites, a download with its progress, picking, the speech roles and
 * removing (with CavCode's warning for a shared model). With `CAVCHAT_SHOTS=DIR` it also saves
 * pictures.
 */
@OptIn(ExperimentalTestApi::class)
class ModelPickerUiTest {
    @AfterTest
    fun tearDown() { stopKoin() }

    private fun ComposeUiTest.shot(name: String) {
        val dir = (System.getProperty("cavchat.shots") ?: System.getenv("CAVCHAT_SHOTS"))?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        val layers = onAllNodes(isRoot()).fetchSemanticsNodes().indices.map { onAllNodes(isRoot())[it].captureToImage().toAwtImage() }
        val out = java.awt.image.BufferedImage(layers[0].width, layers[0].height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { layers.forEach { drawImage(it, 0, 0, null) }; dispose() }
        ImageIO.write(out, "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    private fun ComposeUiTest.exists(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.textShown(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun searchFilterStarDownloadPickAndRemove() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-picker").toString()
        System.setProperty("cavchat.dataDir", dir)
        val catalogFile = File(dir, "test-catalog.json").apply { writeText(PICKER_CATALOG) }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        // slow enough to see the download's progress
        initKoin(desktopModule, LaunchOptions(), fakeEngine(FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 150)))
        val koin = KoinPlatform.getKoin()
        val manager = koin.get<ModelManager>()
        val settings = koin.get<SettingsRepository>()
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        waitUntil(timeoutMillis = 10_000) { textShown("Gemma 4 E2B") }

        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("model-picker") }
        assertTrue(exists("model-smollm2-135m-instruct"))
        assertTrue(exists("model-parakeet-tdt-0.6b-v3"))
        assertTrue(textShown("Available to download"))
        assertTrue(textShown("Dictation"))
        assertTrue(textShown("Also in CavCode"))
        assertTrue(textShown("Recommended"))

        // filters: video is Gemma's alone; dictation shows only the speech-to-text model
        onNodeWithTag("model-filter-Video").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists("model-smollm2-135m-instruct") }
        assertTrue(exists("model-gemma-4-e2b-it"))
        assertTrue(!exists("model-kokoro-82m"))
        onNodeWithTag("model-filter-Video").performClick()
        onNodeWithTag("model-filter-Dictation").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists("model-gemma-4-e2b-it") }
        assertTrue(exists("model-parakeet-tdt-0.6b-v3"))
        onNodeWithTag("model-filter-Dictation").performClick()

        // search
        onNodeWithTag("model-search").performTextInput("kokoro")
        waitUntil(timeoutMillis = 5_000) { !exists("model-gemma-4-e2b-it") }
        assertTrue(exists("model-kokoro-82m"))
        onNodeWithTag("model-search").performTextReplacement("")

        // a favourite is kept, and goes first the next time the picker opens (nothing moves while it is open)
        onNodeWithTag("favourite-smollm2-135m-instruct").performClick()
        waitUntil(timeoutMillis = 5_000) { settings.settings.value.favoriteModels == listOf("smollm2-135m-instruct") }
        assertTrue(!textShown("Favourites"))
        onNodeWithTag("model-picker-close").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists("model-picker") }
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { textShown("Favourites") }

        // a download shows its progress, can be followed in the list, and then the model is used
        onNodeWithTag("get-smollm2-135m-instruct").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("download-smollm2-135m-instruct") }
        assertTrue(exists("cancel-smollm2-135m-instruct"))
        shot("model-picker-downloading")
        waitUntil(timeoutMillis = 20_000) { manager.statusOf("smollm2-135m-instruct") is ModelStatus.Installed }
        // a tap on an installed model's row picks it
        onNodeWithTag("model-smollm2-135m-instruct").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists("model-picker") }
        onNodeWithText("SmolLM2 135M").assertExists()
        assertEquals("smollm2-135m-instruct", settings.settings.value.lastModel)

        // a speech model is picked as the dictation voice, not as the chat's model
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("model-picker") }
        onNodeWithTag("get-parakeet-tdt-0.6b-v3").performClick()
        waitUntil(timeoutMillis = 20_000) { exists("use-parakeet-tdt-0.6b-v3") }
        onNodeWithTag("use-parakeet-tdt-0.6b-v3").performClick()
        waitUntil(timeoutMillis = 5_000) { settings.settings.value.asrEngine == "parakeet-tdt-0.6b-v3" }
        assertTrue(exists("model-picker"))
        shot("model-picker")

        // removing a model CavCode shares warns that it goes from CavCode too
        onNodeWithTag("get-gemma-4-e2b-it").performClick()
        waitUntil(timeoutMillis = 20_000) { exists("more-gemma-4-e2b-it") }
        onNodeWithTag("more-gemma-4-e2b-it").performClick()
        onNodeWithTag("remove-gemma-4-e2b-it").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("remove-confirm") }
        assertTrue(exists("remove-shared-warning"))
        shot("model-picker-remove-shared")
        onNodeWithTag("remove-confirm").performClick()
        waitUntil(timeoutMillis = 10_000) { manager.statusOf("gemma-4-e2b-it") is ModelStatus.NotInstalled }
        waitUntil(timeoutMillis = 5_000) { exists("get-gemma-4-e2b-it") }

        // a model not shared with CavCode: no such warning
        onNodeWithTag("more-smollm2-135m-instruct").performClick()
        onNodeWithTag("remove-smollm2-135m-instruct").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("remove-confirm") }
        assertTrue(!exists("remove-shared-warning"))
    }

    @Test
    fun aModelNoEntryNamesIsNoLongerOfferedAndCanOnlyBeRemoved() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-picker-leftover").toString()
        System.setProperty("cavchat.dataDir", dir)
        val catalogFile = File(dir, "test-catalog.json").apply { writeText(SOURCES_CATALOG) }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        // a phone's store after catalog v4: Pocket TTS under its old name, which catalog v5 does not have
        val runtime = object : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
            var installedNow = listOf(InstalledModel("qwen3-0.6b@v2", "m1", 600_000_000, false), InstalledModel("pocket-tts-en@v2", "m2", 170_000_000, false))
            val removed = mutableListOf<String>()
            override suspend fun installed() = installedNow
            override fun events(): Flow<RuntimeEvent> = flow { emit(RuntimeEvent.Installed(installedNow)); awaitCancellation() }
            override suspend fun remove(model: String): Long {
                removed += model
                installedNow = installedNow.filter { it.model != model }
                return 170_000_000
            }
        }
        initKoin(desktopModule, LaunchOptions(), fakeEngine(runtime))
        val manager = KoinPlatform.getKoin().get<ModelManager>()
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        waitUntil(timeoutMillis = 10_000) { exists("model-selector") }
        waitUntil(timeoutMillis = 10_000) { manager.statusOf("pocket-tts-en") is ModelStatus.Installed }
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("model-pocket-tts-en") }
        assertTrue(textShown("No longer offered"))
        assertTrue(textShown("On this device"))
        // only to remove: no star, no Use, no menu
        assertTrue(exists("remove-leftover-pocket-tts-en"))
        assertTrue(!exists("use-pocket-tts-en") && !exists("favourite-pocket-tts-en") && !exists("more-pocket-tts-en"))
        // the catalog's own model is installed as usual (and in use: the chat picked it)
        assertTrue(exists("model-qwen3-0.6b") && manager.statusOf("qwen3-0.6b") is ModelStatus.Installed)
        shot("model-picker-leftover")

        onNodeWithTag("remove-leftover-pocket-tts-en").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("remove-confirm") }
        assertTrue(onAllNodes(hasText("It is no longer offered, so it cannot be downloaded again.", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        shot("model-picker-leftover-remove")
        onNodeWithTag("remove-confirm").performClick()
        waitUntil(timeoutMillis = 10_000) { !exists("model-pocket-tts-en") }
        assertEquals(listOf("pocket-tts-en@v2"), runtime.removed)
        assertTrue(exists("model-qwen3-0.6b") && manager.statusOf("qwen3-0.6b") is ModelStatus.Installed)
    }

    @Test
    fun aLongCatalogLoadsAsItIsScrolled() = runDesktopComposeUiTest(width = 1000, height = 800) {
        val dir = Files.createTempDirectory("cavchat-picker-long").toString()
        System.setProperty("cavchat.dataDir", dir)
        val models = (1..300).joinToString(",") { n ->
            """{"id":"m$n","name":"Model $n","kind":"chat","capabilities":{"text":true},"products":["chat"],"size_bytes":1000000,"status":"ready"}"""
        }
        val catalogFile = File(dir, "test-catalog.json").apply { writeText("""{"version":4,"models":[$models]}""") }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        initKoin(desktopModule, LaunchOptions(), fakeEngine(FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1)))
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        waitUntil(timeoutMillis = 10_000) { textShown("Model 1") }

        // the window opens before its rows, which come over the next frames
        mainClock.autoAdvance = false
        onNodeWithTag("model-selector").performClick()
        mainClock.advanceTimeByFrame()
        waitForIdle()
        assertTrue(exists("model-picker") && !exists("model-m8"))
        mainClock.autoAdvance = true
        waitForIdle()
        assertTrue(exists("model-m1") && !exists("model-m300"))

        // scrolling to the end of what is loaded brings the next page, down to the last model
        var turns = 0
        while (!exists("model-m300")) {
            assertTrue(turns++ < 200, "the last model never came")
            onNodeWithTag("model-list").performMouseInput { moveTo(center); scroll(30f) }
            waitForIdle()
        }
        assertTrue(turns > 5, "300 models in $turns turns: not paged")

        // a search looks in every model, loaded or not, and starts from the top
        onNodeWithTag("model-search").performTextInput("model 29")
        waitForIdle()
        assertTrue(exists("model-m29") && exists("model-m290"))
        onNodeWithTag("model-search").performTextReplacement("")
        waitForIdle()
        assertTrue(exists("model-m1") && !exists("model-m300"))
    }

    @Test
    fun onAPhoneTheTraitChipsWrapInsteadOfSqueezing() = runDesktopComposeUiTest(width = 360, height = 800) {
        val dir = Files.createTempDirectory("cavchat-picker-phone").toString()
        System.setProperty("cavchat.dataDir", dir)
        val catalogFile = File(dir, "test-catalog.json").apply { writeText(PICKER_CATALOG) }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        initKoin(desktopModule, LaunchOptions(), fakeEngine(FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1)))
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        waitUntil(timeoutMillis = 10_000) { exists("model-selector") }
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("traits-gemma-4-e2b-it") }
        shot("picker-phone")

        // Gemma has five traits: each label keeps its width and stays on one line
        val inGemma = hasAnyAncestor(hasTestTag("traits-gemma-4-e2b-it"))
        for (label in listOf("Images", "Video", "Audio", "Tools", "Reasoning")) {
            val bounds = onAllNodes(hasText(label) and inGemma, useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
            val (w, h) = with(density) { bounds.width.toDp() to bounds.height.toDp() }
            assertTrue(h < 24.dp, "$label is $h tall: its label wrapped")
            assertTrue(w > 4.dp * label.length, "$label is $w wide: squeezed")
        }
    }
}
