package com.bitlakelab.cavchat.platform.webview

import com.bitlakelab.cavchat.platform.PageNavigation
import com.bitlakelab.cavchat.platform.isWebAddress
import com.bitlakelab.cavchat.platform.pageNavigation
import java.awt.GraphicsEnvironment
import java.awt.Window
import javax.swing.SwingUtilities

/** A page to show: its address, whether it goes in an iframe, where it may move and who opens what leaves it. */
internal class PageRequest(
    val url: String,
    val framed: Boolean,
    val stayOn: String?,
    private val browser: (String) -> Unit,
) {
    /**
     * Whether the view may go from [from] to [target] at the top level. An address that belongs in
     * the browser is opened there and not followed.
     */
    fun follows(target: String, userClick: Boolean, from: String?): Boolean {
        if (target == url) return true
        return when (pageNavigation(target, stayOn, userClick, from)) {
            PageNavigation.Follow -> true
            PageNavigation.Block -> false
            PageNavigation.OpenInBrowser -> {
                openInBrowser(target)
                false
            }
        }
    }

    /** Opens a web address in the browser, from any thread; anything else goes nowhere. */
    fun openInBrowser(target: String) {
        if (isWebAddress(target)) SwingUtilities.invokeLater { browser(target) }
    }
}

/** Where a page goes in its window, in the window's pixels: the part of it that shows and the whole of it. */
internal data class PagePlace(
    val x: Int, val y: Int, val width: Int, val height: Int,
    /** The page's corner from the visible part's (zero or negative) and its full size. */
    val pageX: Int, val pageY: Int, val pageWidth: Int, val pageHeight: Int,
    /** Pixels per point of the window's screen. */
    val scale: Double,
)

/** A page in a native view. Called on Swing's thread; the work happens on the engine's own. */
internal interface NativePage {
    /** Moves the view, or hides it when [place] is null. */
    fun place(place: PagePlace?)

    /** Gives the keyboard back to the app. */
    fun blur()

    /** Removes the view and lets its page go. */
    fun close()
}

/** The operating system's web engine. */
internal interface WebEngine {
    /** Shows [request] in the window whose native handle is [window]. */
    fun open(window: Long, request: PageRequest): NativePage
}

/** Finds the system's web engine, the first time something asks for it and the app has a window. */
internal object SystemWebView {
    private val found: WebEngine? by lazy { runCatching { probe(System.getProperty("os.name").orEmpty()) }.onFailure { System.err.println("CavChat: no web view: $it") }.getOrNull() }

    /** The system's engine; null when it has none that works here. Loading it takes a moment, once. */
    val engine: WebEngine? get() = if (hasWindow()) found else null

    val usable: Boolean get() = engine != null

    private fun hasWindow(): Boolean = !GraphicsEnvironment.isHeadless() && Window.getWindows().any { it.isDisplayable }

    // A LinkageError (a library that does not load) counts as no engine: runCatching above takes it.
    private fun probe(os: String): WebEngine? = when {
        os.startsWith("Mac") -> MacWebEngine.load()
        // off until the live tests have passed on a Windows computer: pages open in the browser
        os.startsWith("Windows") -> if (System.getenv("CAVCHAT_WINDOWS_WEBVIEW") == "1") WindowsWebEngine.load() else null
        os.startsWith("Linux") -> LinuxWebEngine.load()
        else -> null
    }
}

/** Runs what native code called back: nothing thrown may cross into it. */
internal inline fun <T> guarded(otherwise: T, work: () -> T): T = try {
    work()
} catch (e: Throwable) {
    System.err.println("CavChat: web view: $e")
    otherwise
}

/** The arguments of a native function, of whatever types they are. */
@Suppress("UNCHECKED_CAST")
internal fun args(vararg values: Any?): Array<Any?> = values as Array<Any?>
