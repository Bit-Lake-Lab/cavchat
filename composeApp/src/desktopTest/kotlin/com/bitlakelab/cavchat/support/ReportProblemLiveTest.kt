package com.bitlakelab.cavchat.support

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.App
import com.bitlakelab.cavchat.LaunchOptions
import com.bitlakelab.cavchat.Route
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.fakeEngine
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.platform.PlatformActions
import androidx.compose.ui.semantics.SemanticsProperties
import org.koin.dsl.module
import org.junit.Assume.assumeTrue
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * One real report, through the app's form, to Bit Lake Lab Support with the build's key: an
 * anonymous ticket (the model runtime is the tests' stand-in). Runs only with
 * `CAVCHAT_SUPPORT_LIVE=<subject>`, the ticket's subject (start it with `[TEST]` and close the
 * ticket afterwards); `CAVCHAT_SHOTS=DIR` saves pictures. It prints the ticket's number and link.
 */
@OptIn(ExperimentalTestApi::class)
class ReportProblemLiveTest {
    private val subject = System.getenv("CAVCHAT_SUPPORT_LIVE")?.takeIf { it.isNotBlank() }

    @AfterTest
    fun tearDown() {
        if (subject != null) stopKoin()
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("CAVCHAT_SHOTS")?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val layers = roots.fetchSemanticsNodes().indices.map { roots[it].captureToImage().toAwtImage() }
        val out = java.awt.image.BufferedImage(layers[0].width, layers[0].height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { layers.forEach { drawImage(it, 0, 0, null) }; dispose() }
        ImageIO.write(out, "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    private fun ComposeUiTest.exists(tag: String) =
        onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun anAnonymousReportReachesSupport() = runDesktopComposeUiTest(width = 1100, height = 820) {
        assumeTrue("set CAVCHAT_SUPPORT_LIVE to the subject of a real test ticket", subject != null)
        assumeTrue("the build has no support key", SupportConfig.BUILT_IN.enabled)
        val dir = Files.createTempDirectory("cavchat-report-live").toString()
        System.setProperty("cavchat.dataDir", dir)
        val opened = mutableListOf<String>()
        initKoin(
            desktopModule, LaunchOptions(route = Route.Settings), fakeEngine(),
            // "Open ticket" is remembered here, not opened in a browser
            module { single<PlatformActions> { object : PlatformActions { override fun openUrl(url: String) = opened.add(url) } } },
        )
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        waitUntil(timeoutMillis = 10_000) { exists("settings-report-problem") }
        onNodeWithTag("settings-report-problem").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("report-dialog") }
        onNodeWithTag("report-type-bug").performClick()
        onNodeWithTag("report-title").performTextInput(subject!!)
        onNodeWithTag("report-description").performTextInput("Integration check; please close.")
        onNodeWithTag("report-name").performScrollTo().performTextInput("Bit Lake Lab test")
        onNodeWithTag("report-email").performScrollTo().performTextInput("admin@bitlakelab.com")
        onNodeWithTag("report-details-toggle").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("report-detail-platform") }
        shot("live-desktop-form")
        onNodeWithTag("report-send").performClick()
        waitUntil(timeoutMillis = 60_000) { exists("report-sent") || exists("report-error") }
        shot("live-desktop-result")
        assertTrue(exists("report-sent"), "Support did not take the report")
        val number = onNodeWithTag("report-ticket-number").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        onNodeWithTag("report-open-ticket").performClick()
        println("LIVE TICKET $number ${opened.single().substringBefore("?k=")}")
        assertTrue(opened.single().startsWith(SupportConfig.BUILT_IN.url.trimEnd('/') + "/t/"))
    }
}
