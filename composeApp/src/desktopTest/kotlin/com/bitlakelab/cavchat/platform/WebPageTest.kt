package com.bitlakelab.cavchat.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import com.bitlakelab.cavchat.platform.webview.Overlays
import com.bitlakelab.cavchat.platform.webview.PagePlace
import com.bitlakelab.cavchat.platform.webview.PageRequest
import com.bitlakelab.cavchat.platform.webview.PageView
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The parts of the desktop's [WebPage] that need no window; [WebPageLiveTest] has the rest. */
@OptIn(ComposeToolingApi::class)
class WebPageTest {
    @Test
    fun aRunWithoutAWindowHasNoWebView() {
        assertFalse(inlineWebViews)
        // and a page composed there is nothing, not a crash
        ImageComposeScene(100, 100) { WebPage("http://127.0.0.1:9/", Modifier.size(50.dp)) }.use { it.render() }
    }

    @Test
    fun aPageIsCutToWhatShowsOfIt() {
        // scrolled 100 up, under a header that ends at 80
        assertEquals(
            PagePlace(10, 80, 600, 220, pageX = 0, pageY = -100, pageWidth = 600, pageHeight = 320, scale = 2.0),
            PageView.place(Rect(10f, 80f, 610f, 300f), Rect(10f, -20f, 610f, 300f), 2.0),
        )
        assertNull(PageView.place(Rect.Zero, Rect(10f, -400f, 610f, -80f), 2.0))
    }

    @Test
    fun whatLeavesThePageOpensOnceInTheBrowser() {
        val opened = mutableListOf<String>()
        val request = PageRequest("http://127.0.0.1:5173/", framed = false, stayOn = "http://127.0.0.1:5173/", browser = opened::add)
        assertTrue(request.follows("http://127.0.0.1:5173/b", userClick = true, from = request.url))
        assertFalse(request.follows("https://example.com/", userClick = false, from = request.url))
        assertFalse(request.follows("https://example.com/", userClick = true, from = request.url))
        assertFalse(request.follows("file:///etc/hosts", userClick = true, from = request.url))
        request.openInBrowser("file:///etc/hosts")
        SwingUtilities.invokeAndWait { }
        assertEquals(listOf("https://example.com/"), opened)
    }

    @Test
    fun popupsOverThePageAndDialogsCoverIt() {
        val visible = Rect(0f, 100f, 200f, 200f)
        fun cover(content: @Composable () -> Unit): Boolean =
            ImageComposeScene(300, 300) {
                Box(Modifier.fillMaxSize()) { Box(Modifier.size(200.dp).then(Overlays.mark(7))) }
                content()
            }.use { scene ->
                repeat(3) { scene.render(it * 16_000_000L) }
                Overlays.cover(scene.semanticsOwners.toList(), 7, visible)
            }
        assertFalse(cover { })
        assertFalse(cover { Popup(offset = IntOffset(0, 0)) { Box(Modifier.size(50.dp)) { Text("a") } } })
        assertTrue(cover { Popup(offset = IntOffset(20, 90)) { Box(Modifier.size(50.dp)) { Text("a") } } })
        assertTrue(cover { Dialog(onDismissRequest = {}) { Box(Modifier.size(20.dp), Alignment.Center) { Text("a") } } })
    }

    @Test
    fun aPageInsideADialogIsNotCoveredByIt() {
        ImageComposeScene(300, 300) {
            Dialog(onDismissRequest = {}) { Box(Modifier.size(200.dp).then(Overlays.mark(8))) }
        }.use { scene ->
            repeat(3) { scene.render(it * 16_000_000L) }
            assertFalse(Overlays.cover(scene.semanticsOwners.toList(), 8, Rect(0f, 0f, 300f, 300f)))
        }
    }
}
