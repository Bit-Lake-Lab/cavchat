package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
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

/** Whether [WebPage] can show pages inline here (on a computer: once the app has a window, if the system has a web engine). */
expect val inlineWebViews: Boolean

/**
 * A web page inside the app (a skill's view, a map, a page the model made); where there is no web
 * view, nothing.
 *
 * With [stayOn], the page only moves within addresses that start with it (see [pageNavigation]):
 * a link the user clicks to anywhere else opens in the browser, and so does a new window.
 */
@Composable
expect fun WebPage(url: String, modifier: Modifier = Modifier, iframe: Boolean = false, stayOn: String? = null)

/**
 * True while something the app draws itself covers its pages (the sidebar's drawer). A computer's
 * web view is a native view above everything the app draws, so it hides meanwhile; dialogs, menus
 * and other popups are noticed without this.
 */
val LocalWebPagesCovered = compositionLocalOf { false }

/** What becomes of a [WebPage]'s attempt to leave for another address. */
enum class PageNavigation { Follow, OpenInBrowser, Block }

/**
 * Whether the page at [from] may take its web view to [target].
 *
 * Web addresses are followed, only under [stayOn] when there is one: the others open in the browser
 * when the user clicked a link ([userClick]) and go nowhere when the page did it by itself. A file
 * is followed only from another file, and other schemes (mail, apps) never.
 */
fun pageNavigation(target: String, stayOn: String? = null, userClick: Boolean = false, from: String? = null): PageNavigation =
    when (target.substringBefore(':', "").lowercase()) {
        "http", "https" -> when {
            stayOn == null || isUnder(target, stayOn) -> PageNavigation.Follow
            userClick -> PageNavigation.OpenInBrowser
            else -> PageNavigation.Block
        }
        // made by the page itself: blob:<the page's origin>/<id>
        "blob" -> if (stayOn == null || isUnder(target.substring(5), stayOn)) PageNavigation.Follow else PageNavigation.Block
        "about" -> PageNavigation.Follow
        "file" -> if (from.orEmpty().startsWith("file:", ignoreCase = true) && (stayOn == null || isUnder(target, stayOn))) PageNavigation.Follow else PageNavigation.Block
        else -> PageNavigation.Block
    }

/** Whether [url] is a web address, the only kind a page may hand to the browser. */
fun isWebAddress(url: String): Boolean = url.substringBefore(':', "").lowercase().let { it == "http" || it == "https" }

/** [url] starts with [prefix] and the match ends where a part of an address does: `…:80` is not a prefix of `…:8080`. */
private fun isUnder(url: String, prefix: String): Boolean {
    if (!url.startsWith(prefix)) return false
    return prefix.endsWith('/') || url.length == prefix.length || url[prefix.length] in "/?#"
}

/** A page holding [url] in a full-size iframe, for pages that only render framed. */
fun iframePage(url: String): String {
    val src = url.replace("&", "&amp;").replace("\"", "&quot;")
    return "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<style>html,body,iframe{margin:0;width:100%;height:100%;border:0}iframe{display:block}</style></head>" +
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
