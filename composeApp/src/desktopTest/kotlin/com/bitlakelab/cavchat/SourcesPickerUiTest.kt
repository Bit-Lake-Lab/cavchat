package com.bitlakelab.cavchat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.engine.InstallErrors
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.LocalRuntimeEvents
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.RuntimeInfo
import com.bitlakelab.cavchat.engine.reported
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A runtime with model sources for the picker: Llama 3.2 (retired) on the device, installs that
 * go through every step (held at half the download until [release]), Kokoro failing for lack of
 * space, and Qwen's licence text.
 */
private class SourcesUiRuntime : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    val installedNow = CopyOnWriteArrayList(listOf(InstalledModel("llama3.2-1b", "2", 1_300_000_000, false)))
    val release = CompletableDeferred<Unit>()
    private val local = LocalRuntimeEvents { installed() }

    override val kind = "cavs-mesh"
    override suspend fun runtimeInfo() = RuntimeInfo(setOf(RuntimeInfo.SOURCES), importer = 1)
    override suspend fun licenseText(model: String) =
        if (model == "qwen3-0.6b") "                                 Apache License\n                           Version 2.0, January 2004\n\nTERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION" else null
    override suspend fun installed(): List<InstalledModel> = installedNow.toList()
    override fun events(): Flow<RuntimeEvent> = local.stream()
    override suspend fun remove(model: String): Long {
        installedNow.removeAll { it.model == model }
        local.installedChanged()
        return 1
    }

    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow {
        if (installedNow.any { it.model == model }) {
            emit(EnsureEvent.Ready(model, "1", 0, false, "fake"))
            return@flow
        }
        emit(EnsureEvent.Progress("resolve", 0, 0))
        if (model == "kokoro") throw InstallFailure(InstallErrors.NO_SPACE, "not enough free space", bytesNeeded = 2_254_857_830, bytesFree = 943_718_400)
        emit(EnsureEvent.Progress("download", 261_320_048, 522_640_096))
        release.await()
        emit(EnsureEvent.Progress("download", 522_640_096, 522_640_096))
        for (p in listOf("verify", "convert", "check", "cleanup")) {
            emit(EnsureEvent.Progress(p, 0, 0))
            kotlinx.coroutines.delay(50)
        }
        installedNow += InstalledModel(model, "1", 600_000_000, false)
        emit(EnsureEvent.Ready(model, "1", 522_640_096, false, "fake"))
    }.reported(model, local)
}

@OptIn(ExperimentalTestApi::class)
class SourcesPickerUiTest {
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
    private fun ComposeUiTest.textShown(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.textIn(tag: String, text: String) =
        onAllNodes(hasText(text, substring = true) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()

    @Test
    fun anUpdateSaysWhatItDownloads() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-update-size").toString()
        System.setProperty("cavchat.dataDir", dir)
        // the runtime's catalog: Qwen at version 2, version 1 here, the update counted by the runtime
        val v2 = SOURCES_CATALOG.replaceFirst("\"version\": 1, \"retired\": false", "\"version\": 2, \"retired\": false")
            .replaceFirst("\"installed\": false, \"update_available\": false", "\"installed\": true, \"installed_version\": 1, \"update_available\": true, \"update_bytes\": 641300000")
        val here = SourcesUiRuntime().apply { installedNow += InstalledModel("qwen3-0.6b", "1", 600_000_000, false) }
        val runtime = object : MeshClient by here {
            override suspend fun hubCatalog() = v2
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
        waitUntil(timeoutMillis = 10_000) { "qwen3-0.6b" in manager.updates.value }
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("update-size-qwen3-0.6b") }
        // 641,300,000 bytes, in the units the app shows sizes in
        assertTrue(textIn("update-size-qwen3-0.6b", "Update · downloads 611.6\u00A0MB"))
        assertTrue(exists("update-qwen3-0.6b"))
        shot("sources-update-size")
    }

    @Test
    fun aConversionAgainThatDownloadsIsTheUsersToStart() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-reconvert").toString()
        System.setProperty("cavchat.dataDir", dir)
        // Qwen is quantized on the device, installed at the catalog's version by an older importer:
        // converting it again downloads what the runtime counts (`reconvert_bytes`)
        val marked = SOURCES_CATALOG.replaceFirst("\"convert\": {\"type\": \"keep\"},", "\"convert\": {\"type\": \"Q4_K_M\"},")
            .replaceFirst(
                "\"installed\": false, \"update_available\": false",
                "\"installed\": true, \"installed_version\": 1, \"update_available\": false, \"reconvert\": true, \"reconvert_bytes\": 520000000",
            )
        val here = SourcesUiRuntime().apply { installedNow += InstalledModel("qwen3-0.6b", "1", 600_000_000, false) }
        val asked = CopyOnWriteArrayList<EnsureOptions>()
        val runtime = object : MeshClient by here {
            override suspend fun hubCatalog() = marked
            override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> =
                if (model == "qwen3-0.6b") flow {
                    asked += options
                    emit(EnsureEvent.Progress("download", 0, 520_000_000))
                    kotlinx.coroutines.delay(50)
                    emit(EnsureEvent.Progress("convert", 0, 0))
                    emit(EnsureEvent.Ready(model, "1", 520_000_000, false, "fake"))
                } else here.ensure(model, options)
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
        waitUntil(timeoutMillis = 10_000) { "qwen3-0.6b" in manager.reconverts.value }
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("reconvert-size-qwen3-0.6b") }
        // 520,000,000 bytes, in the units the app shows sizes in
        assertTrue(textIn("reconvert-size-qwen3-0.6b", "Convert again · downloads 495.9\u00A0MB"))
        assertTrue(exists("reconvert-qwen3-0.6b"))
        shot("sources-reconvert-picker")

        // the model in use: the chat waits for the user, and nothing was asked of the runtime
        onNodeWithTag("model-picker-close").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("gate-reconvert") }
        assertTrue(asked.isEmpty())
        shot("sources-reconvert-gate")
        onNodeWithTag("gate-reconvert").performClick()
        waitUntil(timeoutMillis = 5_000) { asked.isNotEmpty() }
        assertTrue(EnsureArgs.RECONVERT in asked.single().engineArgs)
        waitUntil(timeoutMillis = 5_000) { "qwen3-0.6b" !in manager.reconverts.value }
    }

    @Test
    fun aModelThatNeedsANewerRuntimeIsNotOffered() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-requires").toString()
        System.setProperty("cavchat.dataDir", dir)
        // Phonon's version needs a feature the runtime says it lacks
        val phonon = """
            {"id": "phonon", "name": "Phonon", "kind": "chat", "capabilities": {"text": true}, "size_bytes": 113000000,
             "version": 1, "importer_min": 1, "requires": ["ollama-tensors", "teleport"], "missing_features": ["teleport"],
             "sources": [{"kind": "ollama", "repository": "library/phonon", "tag": "latest", "layers": {"files": []}}],
             "convert": {"type": "keep"}, "installed": false, "update_available": false},
        """.trimIndent()
        val withPhonon = SOURCES_CATALOG.replaceFirst("\"models\": [", "\"models\": [\n$phonon")
        val here = SourcesUiRuntime()
        val runtime = object : MeshClient by here {
            override suspend fun hubCatalog() = withPhonon
            override suspend fun runtimeInfo() = RuntimeInfo(setOf(RuntimeInfo.SOURCES, RuntimeInfo.RANGE_INSTALL), importer = 1)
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
        waitUntil(timeoutMillis = 10_000) { RuntimeInfo.RANGE_INSTALL in manager.runtime.value.features }
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("model-list") }
        onNodeWithTag("model-list").performScrollToNode(hasTestTag("model-phonon"))
        waitUntil(timeoutMillis = 5_000) { exists("needs-update-phonon") }
        assertTrue(textIn("needs-update-phonon", "needs a newer version of CavChat"))
        assertTrue(!exists("get-phonon"))
        // a tap on the row does not start it either
        onNodeWithTag("model-phonon").performClick()
        waitForIdle()
        assertTrue(manager.status.value["phonon"] !is ModelStatus.Downloading)
        shot("sources-needs-newer-runtime")
    }

    @Test
    fun modelsFromPublishersInThePicker() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-sources-picker").toString()
        System.setProperty("cavchat.dataDir", dir)
        // the runtime serves the last good copy it kept
        val catalogFile = File(dir, "test-catalog.json").apply { writeText(SOURCES_CATALOG.replace("\"serial\": 42", "\"serial\": 42, \"offline\": true")) }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        val runtime = SourcesUiRuntime()
        initKoin(desktopModule, LaunchOptions(), fakeEngine(runtime))
        val manager = KoinPlatform.getKoin().get<ModelManager>()
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        // links the app opens, kept here rather than opened in a browser
        val opened = CopyOnWriteArrayList<String>()
        val links = object : androidx.compose.ui.platform.UriHandler {
            override fun openUri(uri: String) { opened += uri }
        }
        setContent {
            CompositionLocalProvider(
                LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner,
                androidx.compose.ui.platform.LocalUriHandler provides links,
            ) { App() }
        }
        waitUntil(timeoutMillis = 10_000) { exists("model-selector") }
        waitUntil(timeoutMillis = 10_000) { manager.runtime.value.sources }
        onNodeWithTag("model-selector").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("model-qwen3-0.6b") }

        assertTrue(exists("picker-catalog-offline"))
        // where the bytes come from, and the licence by its name
        assertTrue(textIn("facts-qwen3-0.6b", "From Ollama"))
        assertTrue(textIn("facts-gemma-3-4b-it", "From Hugging Face"))
        assertTrue(textIn("license-qwen3-0.6b", "Apache-2.0"))
        // hidden or unsupported models are not listed
        assertTrue(!exists("model-gpt-oss-20b") && !exists("model-withheld"))
        // a retired model is listed while it is on the device, to use or remove, never to download
        assertTrue(exists("model-llama3.2-1b"))
        assertTrue(textShown("No longer offered"))
        assertTrue(!exists("get-llama3.2-1b") && !exists("update-llama3.2-1b"))
        assertTrue(exists("more-llama3.2-1b"))
        // a version this runtime's importer is too old for: an update of the app, not a download
        assertTrue(exists("needs-update-gemma-3-4b-it"))
        assertTrue(!exists("get-gemma-3-4b-it"))
        shot("sources-picker")

        // search finds a model by its publisher
        onNodeWithTag("model-search").performTextInput("hugging")
        waitUntil(timeoutMillis = 5_000) { !exists("model-qwen3-0.6b") }
        assertTrue(exists("model-gemma-3-4b-it"))
        onNodeWithTag("model-search").performTextReplacement("")
        waitUntil(timeoutMillis = 5_000) { exists("model-qwen3-0.6b") }

        // the licence text, as its publisher ships it
        onNodeWithTag("license-qwen3-0.6b").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("license-text") }
        assertTrue(textShown("Version 2.0", substring = true))
        shot("sources-license")
        onNodeWithTag("license-close").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists("license-dialog") }
        // a publisher that ships no licence file (most Hugging Face repositories): the terms open
        onNodeWithTag("license-gemma-3-4b-it").performClick()
        waitUntil(timeoutMillis = 5_000) { opened.isNotEmpty() && !exists("license-dialog") }
        assertTrue(opened.single() == "https://ai.google.dev/gemma/terms", opened.toString())

        // an install shows its steps, from where, and how far
        onNodeWithTag("get-qwen3-0.6b").performClick()
        waitUntil(timeoutMillis = 5_000) { textIn("download-qwen3-0.6b", "Step 1 of 4 · Downloading from Ollama") }
        assertTrue(textIn("download-qwen3-0.6b", "of 498.4 MB"))
        shot("sources-downloading")
        runtime.release.complete(Unit)
        waitUntil(timeoutMillis = 10_000) { manager.statusOf("qwen3-0.6b") is ModelStatus.Installed }

        // a failure in plain words: how much space it needs
        onNodeWithTag("model-list").performScrollToNode(hasTestTag("get-kokoro"))
        onNodeWithTag("get-kokoro").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("failed-kokoro") }
        assertTrue(textIn("failed-kokoro", "needs 2.1 GB free, and 900 MB is free"))
        assertTrue(exists("get-kokoro"))
        shot("sources-no-space")

        // removing the retired model says it cannot come back
        onNodeWithTag("model-list").performScrollToNode(hasTestTag("model-llama3.2-1b"))
        onNodeWithTag("more-llama3.2-1b").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("remove-llama3.2-1b") }
        onNodeWithTag("remove-llama3.2-1b").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("remove-confirm") }
        assertTrue(textShown("cannot be downloaded again", substring = true))
        onNodeWithTag("remove-confirm").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists("model-llama3.2-1b") }
    }
}
