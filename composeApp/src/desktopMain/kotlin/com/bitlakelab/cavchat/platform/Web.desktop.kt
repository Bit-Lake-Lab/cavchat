package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.awt.Desktop
import java.net.URI

/** No web view in the desktop app: pages open in the browser instead. */
actual val inlineWebViews: Boolean = false

@Composable
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean, stayOn: String?) = Unit

class DesktopActions : PlatformActions {
    override fun openUrl(url: String): Boolean = runCatching {
        val d = Desktop.getDesktop()
        if (url.startsWith("mailto:") && d.isSupported(Desktop.Action.MAIL)) d.mail(URI(url)) else d.browse(URI(url))
        true
    }.getOrDefault(false)
}
