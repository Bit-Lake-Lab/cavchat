package com.bitlakelab.cavchat.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.ComposeDesktopEntryPoint
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.LocalAwtWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.bitlakelab.cavchat.platform.webview.Overlays
import com.bitlakelab.cavchat.platform.webview.PageRequest
import com.bitlakelab.cavchat.platform.webview.PageView
import com.bitlakelab.cavchat.platform.webview.SystemWebView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.koin.compose.koinInject
import java.awt.Desktop
import java.net.URI

/**
 * True when the app has a window and the system's web engine works here: WKWebView on macOS,
 * WebKitGTK on Linux, the WebView2 runtime on Windows (only with CAVCHAT_WINDOWS_WEBVIEW=1 for
 * now). Without one, and in runs with no window (tests, `snapshot`), pages open in the browser.
 */
actual val inlineWebViews: Boolean get() = SystemWebView.usable

/**
 * The system's web view, a native view placed over the app's window where this composable is and
 * cut to what is visible of it. The app cannot draw over it: it hides while a dialog is open, or a
 * menu or another popup reaches it (see [Overlays]).
 */
@OptIn(ExperimentalComposeUiApi::class, ComposeToolingApi::class)
@Composable
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean, stayOn: String?) {
    val window = LocalAwtWindow.current
    val engine = if (window == null) null else SystemWebView.engine
    if (window == null || engine == null) return
    val actions = koinInject<PlatformActions>()
    key(window, url, iframe, stayOn) {
        val view = remember { PageView(engine, window, PageRequest(url, iframe, stayOn, actions::openUrl)) }
        val covered = LocalWebPagesCovered.current
        DisposableEffect(view) { onDispose { view.close() } }
        DisposableEffect(view, covered) {
            view.covered = covered
            onDispose { }
        }
        LaunchedEffect(view) {
            val scene = window as? ComposeDesktopEntryPoint ?: return@LaunchedEffect
            snapshotFlow { scene.semanticsOwners.toList() }.collectLatest { owners ->
                // a popup moves and grows without any news of it: looked at while there is one
                do {
                    view.overlaid = Overlays.cover(owners, view.id, view.visible)
                    delay(OVERLAY_CHECK_MS)
                } while (owners.size > 1)
            }
        }
        Box(modifier.then(Overlays.mark(view.id)).onGloballyPositioned(view::placed))
    }
}

private const val OVERLAY_CHECK_MS = 50L

class DesktopActions : PlatformActions {
    override fun openUrl(url: String): Boolean = runCatching {
        val d = Desktop.getDesktop()
        if (url.startsWith("mailto:") && d.isSupported(Desktop.Action.MAIL)) d.mail(URI(url)) else d.browse(URI(url))
        true
    }.getOrDefault(false)
}
