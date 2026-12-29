package com.bitlakelab.cavchat.platform.webview

import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

/**
 * A page on the screen: follows where Compose puts it (scrolling, resizing) and is made the first
 * time it shows, so a card the list composes ahead of time loads nothing. On Swing's thread.
 */
internal class PageView(private val engine: WebEngine, private val window: Window, private val request: PageRequest) {
    val id: Int = ids.incrementAndGet()

    /** The part of the window the page shows in; empty while it is scrolled away. */
    var visible: Rect = Rect.Zero
        private set

    /** The app draws over the page: a popup or a dialog. */
    var overlaid = false
        set(value) { field = value; update() }

    /** The app says it covers its pages ([com.bitlakelab.cavchat.platform.LocalWebPagesCovered]). */
    var covered = false
        set(value) { field = value; update() }

    private var whole: Rect = Rect.Zero
    private var page: NativePage? = null
    private var shown: PagePlace? = null
    private var closed = false

    // A click the app receives is outside the page (the page's own go to its native view), which
    // may still have the keyboard.
    private val clicks = AWTEventListener { e ->
        if (e.id == MouseEvent.MOUSE_PRESSED && (e.source as? Component)?.let { SwingUtilities.getWindowAncestor(it) ?: it } === window) page?.blur()
    }

    fun placed(at: LayoutCoordinates) {
        whole = Rect(if (at.isAttached) at.positionInWindow() else Offset.Zero, if (at.isAttached) at.size.toSize() else Size.Zero)
        visible = if (at.isAttached) at.boundsInWindow() else Rect.Zero
        update()
    }

    private fun update() {
        if (closed) return
        val place = if (overlaid || covered) null else place(visible, whole, scale())
        if (place == shown) return
        shown = place
        val handle = handle()
        if (page == null && place != null && handle != 0L) {
            page = engine.open(handle, request)
            Toolkit.getDefaultToolkit().addAWTEventListener(clicks, AWTEvent.MOUSE_EVENT_MASK)
        }
        page?.place(place)
    }

    fun close() {
        if (closed) return
        closed = true
        Toolkit.getDefaultToolkit().removeAWTEventListener(clicks)
        page?.close()
        page = null
    }

    private fun scale(): Double = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0

    private fun handle(): Long = when (val w = window) {
        is ComposeWindow -> w.windowHandle
        is ComposeDialog -> w.windowHandle
        else -> 0L
    }

    companion object {
        private val ids = AtomicInteger()

        /** The place of a page that covers [whole] and shows in [visible]; null when nothing of it does. */
        fun place(visible: Rect, whole: Rect, scale: Double): PagePlace? {
            val left = visible.left.roundToInt()
            val top = visible.top.roundToInt()
            val width = visible.right.roundToInt() - left
            val height = visible.bottom.roundToInt() - top
            if (width <= 0 || height <= 0) return null
            return PagePlace(
                left, top, width, height,
                pageX = whole.left.roundToInt() - left, pageY = whole.top.roundToInt() - top,
                pageWidth = whole.width.roundToInt(), pageHeight = whole.height.roundToInt(), scale = scale,
            )
        }
    }
}
