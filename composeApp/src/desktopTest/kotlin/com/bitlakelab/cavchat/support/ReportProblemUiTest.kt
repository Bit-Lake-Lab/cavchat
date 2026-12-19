package com.bitlakelab.cavchat.support

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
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
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.platform.desktopModule
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "Report a problem" in the real app shell, against [FakeSupportClient]: from Settings › Help,
 * the chat's ⋮ menu and the account menu, the form's checks, the details it shows, a failure and
 * a retry, the ticket's number and its link. With `CAVCHAT_SHOTS=DIR` it saves a picture of each
 * state.
 */
@OptIn(ExperimentalTestApi::class)
class ReportProblemUiTest {
    private val opened = mutableListOf<String>()

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = (System.getProperty("cavchat.shots") ?: System.getenv("CAVCHAT_SHOTS"))?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val layers = roots.fetchSemanticsNodes().indices.map { roots[it].captureToImage().toAwtImage() }
        val out = java.awt.image.BufferedImage(layers[0].width, layers[0].height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { layers.forEach { drawImage(it, 0, 0, null) }; dispose() }
        ImageIO.write(out, "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    /** The real app on [route], its reports going to [client]. */
    private fun ComposeUiTest.start(route: Route, client: SupportClient, key: String = "pk_0123456789abcdefXYZ") {
        val dir = Files.createTempDirectory("cavchat-report-ui").toString()
        System.setProperty("cavchat.dataDir", dir)
        initKoin(
            desktopModule, LaunchOptions(route = route), fakeEngine(),
            module {
                single { SupportConfig("https://support.example.com", key) }
                single<SupportClient> { client }
                single<PlatformActions> { object : PlatformActions { override fun openUrl(url: String) = opened.add(url) } }
            },
        )
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
    }

    private fun ComposeUiTest.exists(tag: String) =
        onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.await(tag: String) = waitUntil(timeoutMillis = 10_000) { exists(tag) }

    private fun ComposeUiTest.node(tag: String): SemanticsNodeInteraction = onNodeWithTag(tag)

    @Test
    fun aReportFromSettingsWithItsDetailsAndTheTicketsNumber() = runDesktopComposeUiTest(width = 1100, height = 820) {
        val client = FakeSupportClient()
        start(Route.Settings, client)
        await("settings-report-problem")
        node("settings-report-problem").performScrollTo()
        shot("settings-help")
        node("settings-report-problem").performClick()
        await("report-dialog")
        assertTrue(exists("report-identity-anonymous"))
        shot("report-form")

        // nothing typed: what to fix, and nothing sent
        node("report-send").performClick()
        await("report-title-problem")
        assertTrue(exists("report-description-problem") && exists("report-name-problem") && exists("report-email-problem"))
        shot("report-form-problems")
        assertTrue(client.submissions.isEmpty())

        onNodeWithTag("report-type-feature").performClick()
        onNodeWithTag("report-title").performTextInput("Dark mode for the picker")
        onNodeWithTag("report-description").performTextInput("The model picker is too bright at night.")
        onNodeWithTag("report-name").performScrollTo().performTextInput("Bit Lake Lab test")
        onNodeWithTag("report-email").performScrollTo().performTextInput("admin@bitlakelab.com")
        waitUntil { !exists("report-title-problem") && !exists("report-email-problem") }

        // exactly what is sent, before it is sent
        node("report-details-toggle").performScrollTo().performClick()
        await("report-details")
        waitUntil(timeoutMillis = 10_000) { exists("report-detail-platform") }
        node("report-detail-platform").assertTextContains(System.getProperty("os.name").let {
            when {
                it.startsWith("Mac") -> "macos"
                it.startsWith("Windows") -> "windows"
                else -> "linux"
            }
        }, substring = true)
        node("report-detail-screen").assertTextContains("settings", substring = true)
        node("report-detail-signed_in").assertTextContains("false", substring = true)
        shot("report-form-details")

        node("report-send").performClick()
        await("report-sent")
        node("report-ticket-number").assertTextContains("#1", substring = true)
        node("report-sent-body").assertTextContains("admin@bitlakelab.com", substring = true)
        shot("report-sent")

        val s = client.submissions.single()
        assertEquals("feature", s.ticket.category)
        assertEquals("Dark mode for the picker", s.ticket.subject)
        assertEquals(TicketReporter("Bit Lake Lab test", "admin@bitlakelab.com", s.ticket.locale), s.ticket.reporter)
        assertEquals("settings", s.ticket.context.metadata["screen"])
        assertTrue(s.ticket.context.userAgent.startsWith("CavChat/"))
        assertEquals(null, s.idToken)

        node("report-open-ticket").performClick()
        assertEquals("https://support.example.com/t/1?k=key", opened.last())
        node("report-done").performClick()
        waitUntil { !exists("report-dialog") }
    }

    @Test
    fun fromTheChatMenuAFailureKeepsTheReportForARetry() = runDesktopComposeUiTest(width = 1100, height = 820) {
        val client = FakeSupportClient(SupportResult.Failed(SupportError.Network))
        start(Route.Home, client)
        await("chat-menu")
        node("chat-menu").performClick()
        await("chat-report-problem")
        node("chat-report-problem").performClick()
        await("report-dialog")
        onNodeWithTag("report-title").performTextInput("It crashes")
        onNodeWithTag("report-description").performTextInput("When I open the picker.")
        onNodeWithTag("report-name").performScrollTo().performTextInput("Ana")
        onNodeWithTag("report-email").performScrollTo().performTextInput("ana@example.com")
        node("report-send").performClick()
        await("report-error")
        node("report-send").assertTextContains("Try again")
        shot("report-failed")
        assertEquals("chat", client.submissions.single().ticket.context.metadata["screen"])

        node("report-send").performClick()
        await("report-sent")
        assertEquals(2, client.submissions.size)
    }

    @Test
    fun theAccountMenuOpensItForTheScreenOnShow() = runDesktopComposeUiTest(width = 1100, height = 820) {
        val client = FakeSupportClient()
        start(Route.CavCode, client)
        await("account-row")
        node("account-row").performClick()
        await("account-menu-report-problem")
        shot("account-menu-report")
        node("account-menu-report-problem").performClick()
        await("report-dialog")
        node("report-details-toggle").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("report-detail-screen") }
        node("report-detail-screen").assertTextContains("account_menu/cavcode")
    }

    @Test
    fun aPhoneShowsTheFormFullScreen() = runDesktopComposeUiTest(width = 390, height = 844) {
        start(Route.Settings, FakeSupportClient())
        await("settings-report-problem")
        node("settings-report-problem").performScrollTo().performClick()
        await("report-dialog")
        node("report-send").assertExists()
        shot("report-form-phone")
        onNodeWithTag("report-title").performTextInput("It crashes")
        onNodeWithTag("report-description").performTextInput("When I open the picker.")
        onNodeWithTag("report-name").performScrollTo().performTextInput("Ana")
        onNodeWithTag("report-email").performScrollTo().performTextInput("ana@example.com")
        node("report-send").performClick()
        await("report-sent")
        node("report-done").assertExists()
        shot("report-sent-phone")
    }

    @Test
    fun inSpanishTheFormSpeaksSpanish() {
        val before = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("es-ES"))
        try {
            runDesktopComposeUiTest(width = 1100, height = 820) {
                val client = FakeSupportClient()
                start(Route.Settings, client)
                await("settings-report-problem")
                node("settings-report-problem").performScrollTo().performClick()
                await("report-dialog")
                assertEquals(2, onAllNodesWithText("Reportar un problema").fetchSemanticsNodes().size) // the row and the form
                onNodeWithText("Opinión").assertExists()
                node("report-send").assertTextContains("Enviar")
                shot("report-form-es")
                onNodeWithTag("report-title").performTextInput("Prueba")
                onNodeWithTag("report-description").performTextInput("Descripción")
                onNodeWithTag("report-name").performScrollTo().performTextInput("Ana")
                onNodeWithTag("report-email").performScrollTo().performTextInput("ana@example.com")
                node("report-send").performClick()
                await("report-sent")
                onNodeWithText("Gracias, lo recibimos").assertExists()
                shot("report-sent-es")
                assertEquals("es", client.submissions.single().ticket.locale)
            }
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun withoutASupportKeyThereIsNoEntry() = runDesktopComposeUiTest(width = 1100, height = 820) {
        start(Route.Settings, FakeSupportClient(), key = "")
        await("storage-models")
        assertTrue(!exists("settings-report-problem"))

    }
}
