package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Runs a skill's script page in a hidden web view and returns what its
 * `window.ai_edge_gallery_get_result(data)` resolves to (Gallery's skill contract).
 */
interface JsEngine {
    /** False where the platform has no web view (desktop): skills with scripts then need a native version. */
    val available: Boolean

    /** [pagePath] is a file on this device; [data] the JSON string the model passed. */
    suspend fun run(pagePath: String, data: String): String
}

object NoJsEngine : JsEngine {
    override val available = false
    override suspend fun run(pagePath: String, data: String): String = error("no web view on this platform")
}

/** Whether [WebPage] can show pages inline here. */
expect val inlineWebViews: Boolean

/**
 * A web page inside the app (a skill's view, a map, a page the model made); where there is no web
 * view, nothing. With [stayOn], the page cannot leave the addresses that start with it: a link the
 * user follows elsewhere opens in the browser.
 */
@Composable
expect fun WebPage(url: String, modifier: Modifier = Modifier, iframe: Boolean = false, stayOn: String? = null)

/** A page holding [url] in a full-size iframe, for pages that only render framed. */
fun iframePage(url: String): String {
    val src = url.replace("&", "&amp;").replace("\"", "&quot;")
    return "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<style>html,body,iframe{margin:0;width:100%;height:100%;border:0}</style></head>" +
        "<body><iframe src=\"$src\" allowfullscreen></iframe></body></html>"
}

/** Things the app hands to the platform: links and mail. */
interface PlatformActions {
    /** Opens [url] in the browser or the app that handles it (maps, mail). */
    fun openUrl(url: String): Boolean

    fun sendEmail(to: String, subject: String, body: String): Boolean =
        openUrl("mailto:${encode(to)}?subject=${encode(subject)}&body=${encode(body)}")

    companion object {
        fun encode(s: String): String = buildString {
            s.encodeToByteArray().forEach { b ->
                val c = b.toInt().toChar()
                if (c.isLetterOrDigit() && b >= 0 || c in "-_.~") append(c) else append('%' + (b.toInt() and 0xff).toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}
