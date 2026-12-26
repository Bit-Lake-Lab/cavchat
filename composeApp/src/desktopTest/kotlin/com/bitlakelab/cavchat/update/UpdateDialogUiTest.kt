package com.bitlakelab.cavchat.update

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.bitlakelab.cavchat.settings.ThemeMode
import com.bitlakelab.cavchat.ui.theme.CavChatTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The update dialog in each state: its texts, its buttons and what they call. With
 * `CAVCHAT_SHOTS=DIR` it saves a picture of each state.
 */
@OptIn(ExperimentalTestApi::class)
class UpdateDialogUiTest {
    private val release = DesktopRelease("macos", "0.1.2", "https://x/f", "CavChat-0.1.2-macos-arm64.dmg", 180L * 1024 * 1024, "a".repeat(64))
    private val clicks = mutableListOf<String>()

    private fun ComposeUiTest.show(initial: UpdateState, windows: Boolean = false): (UpdateState) -> Unit {
        var state by mutableStateOf(initial)
        setContent {
            CavChatTheme(ThemeMode.Light) {
                UpdateDialog(
                    state, windows,
                    onAccept = { clicks += "accept" }, onLater = { clicks += "later" }, onCancel = { clicks += "cancel" },
                    onWebsite = { clicks += "website" }, onClose = { clicks += "close" },
                )
            }
        }
        return { state = it }
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = (System.getProperty("cavchat.shots") ?: System.getenv("CAVCHAT_SHOTS"))?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        val image = onAllNodesWithTag("update-dialog", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let {
            onNodeWithTag("update-dialog").captureToImage()
        } ?: onNode(isRoot()).captureToImage()
        File(dir).mkdirs()
        ImageIO.write(image.toAwtImage(), "png", File(dir, "update-$name.png"))
    }

    @Test
    fun offerWithUpdateAndLater() = runDesktopComposeUiTest(800, 600) {
        show(UpdateState.Available(release, "0.1.1", canInstall = true))
        onNodeWithTag("update-title").assertTextContains("CavChat 0.1.2 is available")
        onNodeWithText("You have version 0.1.1", substring = true).assertExists()
        onNodeWithText("180 MB", substring = true).assertExists()
        shot("available")
        onNodeWithText("Update and restart").performClick()
        onNodeWithText("Later").performClick()
        assertEquals(listOf("accept", "later"), clicks)
    }

    @Test
    fun offerWithoutAnInstallationPointsToTheWebsite() = runDesktopComposeUiTest(800, 600) {
        show(UpdateState.Available(release, "0.1.1", canInstall = false))
        onNodeWithText("Download the new version from the website", substring = true).assertExists()
        onNodeWithText("Download from the website").performClick()
        assertEquals(listOf("website"), clicks)
    }

    @Test
    fun progressThenRestart() = runDesktopComposeUiTest(800, 600) {
        val set = show(UpdateState.Downloading(release, 45L * 1024 * 1024, release.size))
        onNodeWithTag("update-title").assertTextContains("Downloading CavChat 0.1.2")
        onNodeWithText("45 MB of 180 MB").assertExists()
        onNodeWithTag("update-progress").assertExists()
        shot("downloading")
        onNodeWithText("Cancel").performClick()
        assertEquals(listOf("cancel"), clicks)
        set(UpdateState.Installing(release, asksPassword = true))
        onNodeWithTag("update-title").assertTextContains("Installing CavChat 0.1.2")
        onNodeWithText("Enter your password if your computer asks for it.").assertExists()
        shot("installing")
        set(UpdateState.Restarting(release))
        onNodeWithTag("update-title").assertTextContains("Restarting CavChat")
        onNodeWithText("CavChat closes and opens again with the new version.").assertExists()
    }

    @Test
    fun windowsSaysItsInstallerRunsAfterwards() = runDesktopComposeUiTest(800, 600) {
        show(UpdateState.Restarting(release), windows = true)
        onNodeWithText("CavChat closes while Windows installs the update", substring = true).assertExists()
    }

    @Test
    fun failureOffersRetryWebsiteAndClose() = runDesktopComposeUiTest(800, 600) {
        val set = show(UpdateState.Failed(release, FailReason.Network, "offline"))
        onNodeWithTag("update-title").assertTextContains("The update wasn't installed")
        onNodeWithTag("update-error").assertTextContains("couldn't download the update", substring = true)
        shot("failed")
        onNodeWithText("Try again").performClick()
        onNodeWithText("Download from the website").performClick()
        onNodeWithText("Close").performClick()
        assertEquals(listOf("accept", "website", "close"), clicks)
        // an app we didn't sign: no retry, the website
        clicks.clear()
        set(UpdateState.Failed(release, FailReason.Signature, "x"))
        onNodeWithTag("update-error").assertTextContains("isn't signed by Bit Lake Lab", substring = true)
        onNodeWithText("Try again").assertDoesNotExist()
        onNodeWithText("Download from the website").performClick()
        assertEquals(listOf("website"), clicks)
    }

    @Test
    fun stepsByHand() = runDesktopComposeUiTest(800, 600) {
        val set = show(UpdateState.Manual(release, ManualKind.MacDmg, File("/x.dmg")))
        onNodeWithTag("update-title").assertTextContains("Finish the update")
        onNodeWithText("drag CavChat to the Applications folder", substring = true).assertExists()
        onNodeWithText("OK").performClick()
        assertEquals(listOf("close"), clicks)
        set(UpdateState.Manual(release, ManualKind.LinuxDeb, File("/x.deb")))
        onNodeWithText("install the package", substring = true).assertExists()
    }

    @Test
    fun idleShowsNothing() = runDesktopComposeUiTest(800, 600) {
        show(UpdateState.Idle)
        onNodeWithTag("update-dialog").assertDoesNotExist()
    }
}
