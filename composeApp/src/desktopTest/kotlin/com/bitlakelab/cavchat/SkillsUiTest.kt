package com.bitlakelab.cavchat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.sun.net.httpserver.HttpServer
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatform
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Settings (sections, default model, storage and the previous version's space), Settings ›
 * Skills (on/off, add from a link, remove) and skills in the chat (/ and the skills button).
 * With `CAVCHAT_SHOTS=DIR` it saves pictures of each.
 */
@OptIn(ExperimentalTestApi::class)
class SkillsUiTest {
    private var server: HttpServer? = null

    @AfterTest
    fun tearDown() {
        stopKoin()
        server?.stop(0)
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = (System.getProperty("cavchat.shots") ?: System.getenv("CAVCHAT_SHOTS"))?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        val layers = onAllNodes(isRoot()).fetchSemanticsNodes().indices.map { onAllNodes(isRoot())[it].captureToImage().toAwtImage() }
        val out = java.awt.image.BufferedImage(layers[0].width, layers[0].height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { layers.forEach { drawImage(it, 0, 0, null) }; dispose() }
        ImageIO.write(out, "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    private fun ComposeUiTest.exists(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The app on [route], with Gemma 4 E2B (it calls tools) on the device; the data folder. */
    private fun ComposeUiTest.start(route: Route, prepare: (File) -> Unit = {}): File {
        val dir = Files.createTempDirectory("cavchat-skills-ui").toFile()
        System.setProperty("cavchat.dataDir", dir.path)
        val catalogFile = File(dir, "test-catalog.json").apply { writeText(PICKER_CATALOG) }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        val state = File(dir, "fake-installed.json").apply { writeText("""["gemma-4-e2b-it"]""") }
        prepare(dir)
        initKoin(desktopModule, LaunchOptions(route = route), fakeEngine(FakeMeshClient(state.absolutePath, tokenDelayMs = 1, stepDelayMs = 1)))
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        return dir
    }

    @Test
    fun settingsHasTheSectionsOfAChatAppAndFreesThePreviousVersion() = runComposeUiTest {
        val dir = start(Route.Settings) { d ->
            // the previous version's own store, holding a model the catalog no longer has
            File(d, "mesh").mkdirs()
            File(d, "mesh/pins.json").writeText("""{"functiongemma-270m-it":{"ref":"functiongemma-270m-it@v1"}}""")
            File(d, "mesh/blobs").apply { mkdirs() }.resolve("a").writeBytes(ByteArray(3 * 1024 * 1024))
        }
        waitUntil(timeoutMillis = 15_000) { exists("settings-skills") && exists("licence-gemma-4-e2b-it") }
        for (t in listOf("Account", "Appearance", "Default model", "Skills", "Voice", "CavCode", "Storage", "About", "Licences")) {
            onAllNodesWithText(t).onFirst().assertExists()
        }
        // nothing about the runtime or where models come from: it is always CAVS Mesh
        for (t in listOf("CAVS DB server", "Catalog URL", "CPU threads", "Engine")) {
            assertTrue(onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isEmpty(), t)
        }
        onNodeWithText("1 model · 64 MB").assertExists()
        shot("settings")

        val settings = KoinPlatform.getKoin().get<SettingsRepository>()
        onNodeWithTag("default-model").performScrollTo().performClick()
        onNodeWithTag("default-model-gemma-4-e2b-it").performClick()
        waitUntil(timeoutMillis = 5_000) { settings.settings.value.defaultModel == "gemma-4-e2b-it" }
        onNodeWithTag("default-model").assertTextContains("Gemma 4 E2B", substring = true)

        // direct connections to CavCode: on by default, turned off and on again here
        assertTrue(settings.settings.value.directConnections)
        onNodeWithTag("settings-direct-connections").performScrollTo().assertIsOn()
        shot("settings-direct-connections")
        onNodeWithTag("settings-direct-connections").performClick()
        waitUntil(timeoutMillis = 5_000) { !settings.settings.value.directConnections }
        onNodeWithTag("settings-direct-connections").assertIsOff().performClick()
        waitUntil(timeoutMillis = 5_000) { settings.settings.value.directConnections }

        // the previous version's space: offered, warned about by name, freed on confirmation
        waitUntil(timeoutMillis = 10_000) { exists("free-previous") }
        onNodeWithText("Free 3 MB used by the previous version", substring = true).assertExists()
        onNodeWithTag("free-previous").performScrollTo().performClick()
        onNodeWithTag("free-previous-lost").assertExists()
        onNodeWithText("functiongemma-270m-it", substring = true).assertExists()
        shot("settings-free-previous")
        onNodeWithTag("free-previous-confirm").performClick()
        waitUntil(timeoutMillis = 10_000) { exists("freed-previous") }
        assertFalse(File(dir, "mesh").exists())
        assertFalse(exists("free-previous"))

        onNodeWithTag("settings-skills").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("skills-list") }
    }

    @Test
    fun skillsAreTurnedOffAddedFromALinkAndRemoved() = runComposeUiTest {
        val md = "---\nname: haiku\ndescription: Writes a haiku about what the user names.\n---\nThree lines: five, seven and five syllables."
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/skills/haiku/SKILL.md") { ex ->
                val b = md.encodeToByteArray()
                ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            createContext("/") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
            start()
        }
        start(Route.Skills)
        waitUntil(timeoutMillis = 15_000) { exists("skill-calculate-hash") && exists("skill-qr-code") }
        val skills = KoinPlatform.getKoin().get<SkillRepository>()
        // a script skill this computer cannot run (no web view) says so; Wikipedia runs natively
        onAllNodesWithText("Needs a web view: not on this device").onFirst().assertExists()

        onNodeWithTag("skill-toggle-kitchen-adventure").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { "kitchen-adventure" in skills.disabled.value }

        onNodeWithTag("add-skill").performClick()
        assertTrue(exists("add-skill-folder"), "folders can be picked on a computer")
        onNodeWithTag("add-skill-url").performClick()
        onNodeWithTag("skill-url-field").performTextInput("http://127.0.0.1:${server!!.address.port}/skills/haiku")
        onNodeWithTag("skill-url-add").performClick()
        waitUntil(timeoutMillis = 10_000) { exists("skill-haiku") }
        onNodeWithText("Added \u201Chaiku\u201D.").assertExists()
        onNodeWithText("Added").assertExists()
        shot("skills")

        onNodeWithTag("skill-delete-haiku").performClick()
        onNodeWithTag("skill-delete-confirm").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists("skill-haiku") }
        assertEquals(null, skills.find("haiku"))
    }

    @Test
    fun inTheChatSlashPicksASkillAndTheSkillsButtonListsThem() = runComposeUiTest {
        start(Route.Home)
        waitUntil(timeoutMillis = 15_000) { exists("skills") && exists("empty-chat") }

        // the skills button lists what this model can use here
        onNodeWithTag("skills").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("skill-menu-calculate-hash") }
        assertTrue(exists("skill-menu-query-wikipedia"))
        assertFalse(exists("skill-menu-qr-code"), "a web-view skill is not offered on a computer")
        assertTrue(exists("skills-manage"))
        shot("chat-skills-menu")
        onNodeWithTag("skill-menu-calculate-hash").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("picked-skill") }
        onNodeWithTag("picked-skill").performClick() // dropped again
        waitUntil(timeoutMillis = 5_000) { !exists("picked-skill") }

        // / and a few letters: the matching skills, picked with a click
        onNodeWithTag("chat-input").performTextInput("/kitch")
        waitUntil(timeoutMillis = 5_000) { exists("skill-suggestion-kitchen-adventure") }
        assertFalse(exists("skill-suggestion-calculate-hash"))
        shot("chat-slash-skills")
        onNodeWithTag("skill-suggestion-kitchen-adventure").performClick()
        waitUntil(timeoutMillis = 5_000) { exists("picked-skill") && !exists("skill-suggestions") }

        onNodeWithTag("chat-input").performTextInput("Plan a dinner")
        onNodeWithTag("send").performClick()
        waitUntil(timeoutMillis = 10_000) { exists("message-skill") }
        onNodeWithText("kitchen-adventure").assertExists()
        assertFalse(exists("picked-skill"))
        waitUntil(timeoutMillis = 10_000) { exists("send") }
        shot("chat-skill-message")
    }
}
