package com.bitlakelab.cavchat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.ui.chat.Composer
import com.bitlakelab.cavchat.ui.chat.ComposerCapabilities
import com.bitlakelab.cavchat.ui.chat.PendingAttachment
import com.bitlakelab.cavchat.settings.ThemeMode
import com.bitlakelab.cavchat.ui.theme.CavChatTheme
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The chat's input bar follows the model: Gemma 4 (images, video, audio, thinking) against a
 * text-only model, which keeps only text files; a draft's attachment the model does not take is
 * greyed. With `CAVCHAT_SHOTS=DIR` it saves pictures of both bars.
 */
@OptIn(ExperimentalTestApi::class)
class ComposerUiTest {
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

    @Test
    fun theBarShowsWhatTheModelTakes() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-composer").toString()
        System.setProperty("cavchat.dataDir", dir)
        val catalogFile = File(dir, "test-catalog.json").apply { writeText(PICKER_CATALOG) }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        // both chat models already on the device
        val state = File(dir, "fake-installed.json").apply { writeText("""["gemma-4-e2b-it","smollm2-135m-instruct"]""") }
        initKoin(desktopModule, LaunchOptions(), fakeEngine(FakeMeshClient(state.absolutePath, tokenDelayMs = 1, stepDelayMs = 1)))
        val settings = KoinPlatform.getKoin().get<SettingsRepository>()
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }

        // Gemma 4 E2B: images, video, audio, text files and thinking
        waitUntil(timeoutMillis = 15_000) { exists("attach-video") && exists("empty-chat") }
        for (tag in listOf("attach-image", "attach-video", "attach-audio", "attach-file", "think")) assertTrue(exists(tag), tag)
        onNodeWithTag("attach-image", useUnmergedTree = true).assertIsEnabled()
        // thinking is the model's setting, kept
        onNodeWithTag("think").performClick()
        waitUntil(timeoutMillis = 5_000) { settings.settings.value.modelConfigs["gemma-4-e2b-it"]?.thinking == true }
        shot("composer-gemma-4-e2b")

        // a text-only model: text files only
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("model-smollm2-135m-instruct") }
        onNodeWithTag("model-smollm2-135m-instruct").performClick()
        waitUntil(timeoutMillis = 10_000) { !exists("attach-video") && exists("empty-chat") }
        assertTrue(exists("attach-file"))
        for (tag in listOf("attach-image", "attach-audio", "think")) assertTrue(!exists(tag), tag)
        shot("composer-smollm2-text-only")
    }

    @Test
    fun anAttachmentTheModelDoesNotTakeIsGreyedAndNotSendable() = runComposeUiTest {
        val image = PendingAttachment(PendingAttachment.Kind.Image, "cat.jpg", "image/jpeg", byteArrayOf())
        val file = PendingAttachment(PendingAttachment.Kind.Text, "notes.md", "text/plain", "hi".encodeToByteArray())
        var attachments by androidx.compose.runtime.mutableStateOf(listOf(image))
        setContent {
            CavChatTheme(ThemeMode.Dark) {
                Composer(
                    text = "", onText = {}, attachments = attachments, onAttach = {}, onRemove = {}, busy = false, enabled = true,
                    onSend = {}, onStop = {}, capabilities = ComposerCapabilities(files = true), placeholder = "Message",
                    isSupported = { it.kind == PendingAttachment.Kind.Text },
                )
            }
        }
        assertTrue(exists("attachment-unsupported"))
        onNodeWithTag("send").assertIsNotEnabled()
        attachments = listOf(image, file)
        waitForIdle()
        assertTrue(exists("attachment"))
        onNodeWithTag("send").assertIsEnabled()
    }
}
