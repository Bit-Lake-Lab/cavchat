package com.bitlakelab.cavchat.platform.webview

import com.bitlakelab.cavchat.platform.PageNavigation
import com.bitlakelab.cavchat.platform.iframePage
import com.bitlakelab.cavchat.platform.isWebAddress
import com.bitlakelab.cavchat.platform.pageNavigation
import com.sun.jna.Callback
import com.sun.jna.NativeLibrary
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.NativeLongByReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * WebKitGTK (GTK 3, the 4.1 API) in an X11 window put inside the app's, which is
 * an X11 window too, also under Wayland. A GTK window without decorations cuts the page to its
 * visible part. GTK runs on a thread of its own.
 */
internal class LinuxWebEngine private constructor(private val webkit: NativeLibrary) : WebEngine {
    private val gtk = NativeLibrary.getInstance("libgtk-3.so.0")
    private val gdk = NativeLibrary.getInstance("libgdk-3.so.0")
    private val gobject = NativeLibrary.getInstance("libgobject-2.0.so.0")
    private val x11 = NativeLibrary.getInstance("libX11.so.6")

    private val work = ConcurrentLinkedQueue<() -> Unit>()
    private val runNext = Idle {
        guarded(Unit) { work.poll()?.invoke() }
        0
    }

    /** False when GTK cannot open the display: pages then stay empty. */
    private val started: Boolean by lazy {
        val ready = CountDownLatch(1)
        var ok = false
        thread(name = "webkitgtk", isDaemon = true) {
            // Shared buffers from the graphics driver do not reach a window inside another one on
            // some drivers, which leaves the page blank.
            NativeLibrary.getInstance("libc.so.6").getFunction("setenv").invokeInt(args("WEBKIT_DISABLE_DMABUF_RENDERER", "1", 0))
            // Java's own GTK use (file dialogs) takes this lock too.
            gdk.getFunction("gdk_threads_init").invokeVoid(args())
            gdk.getFunction("gdk_threads_enter").invokeVoid(args())
            gdk.getFunction("gdk_set_allowed_backends").invokeVoid(args("x11"))
            ok = gtk.getFunction("gtk_init_check").invokeInt(args(null, null)) != 0
            ready.countDown()
            if (ok) gtk.getFunction("gtk_main").invokeVoid(args())
            gdk.getFunction("gdk_threads_leave").invokeVoid(args())
        }
        ready.await(5, TimeUnit.SECONDS)
        ok
    }

    private fun onThread(action: () -> Unit) {
        if (!started) return
        work.add(action)
        gdk.getFunction("gdk_threads_add_idle").invokeInt(args(runNext, null))
    }

    /** One context for the app's pages: they share their storage while the app runs, and none of it is written to disk. */
    private val context: Pointer by lazy { webkit.getFunction("webkit_web_context_new_ephemeral").invokePointer(args()) }

    private fun connect(widget: Pointer, signal: String, code: Callback): NativeLong =
        NativeLong(gobject.getFunction("g_signal_connect_data").invokeLong(args(widget, signal, code, null, null, 0)))

    override fun open(window: Long, request: PageRequest): NativePage = Page(window, request)

    private inner class Page(private val parent: Long, private val request: PageRequest) : NativePage {
        private var clip: Pointer? = null
        private var layout: Pointer? = null
        private var web: Pointer? = null
        private var display: Pointer? = null
        private var xid = 0L
        private var closed = false
        private var keyboardFrom = 0L
        private var signals = emptyList<NativeLong>()
        private val next = AtomicReference<PagePlace?>()
        private val hidden = PagePlace(0, 0, 0, 0, 0, 0, 0, 0, 1.0)

        override fun place(place: PagePlace?) {
            if (next.getAndSet(place ?: hidden) == null) onThread { next.getAndSet(null)?.let { trapped { move(it) } } }
        }

        override fun blur() = onThread { trapped(::giveKeyboardBack) }

        override fun close() {
            val done = CountDownLatch(1)
            onThread {
                closed = true
                trapped {
                    giveKeyboardBack()
                    // the web view may outlive its widget for a while: this page's code goes with the page
                    web?.let { w -> signals.filter { gobject.getFunction("g_signal_handler_is_connected").invokeInt(args(w, it)) != 0 }.forEach { gobject.getFunction("g_signal_handler_disconnect").invokeVoid(args(w, it)) } }
                    clip?.let { gtk.getFunction("gtk_widget_destroy").invokeVoid(args(it)) }
                    listOfNotNull(web, clip).forEach { gobject.getFunction("g_object_unref").invokeVoid(args(it)) }
                }
                clip = null; layout = null; web = null
                done.countDown()
            }
            // The app's window may go right after this, and X would take ours with it under GTK's feet.
            if (started) done.await(500, TimeUnit.MILLISECONDS)
        }

        private fun move(place: PagePlace) {
            if (closed) return
            if (place === hidden) {
                giveKeyboardBack()
                clip?.let { gtk.getFunction("gtk_widget_hide").invokeVoid(args(it)) }
                return
            }
            val fresh = clip == null
            val clip = clip ?: create() ?: return
            val web = web ?: return
            // GTK counts in whole scale steps; the rest of the screen's scale is the page's zoom
            val step = gtk.getFunction("gtk_widget_get_scale_factor").invokeInt(args(clip)).coerceAtLeast(1).toDouble()
            fun units(px: Int) = (px / step).roundToInt()
            webkit.getFunction("webkit_web_view_set_zoom_level").invokeVoid(args(web, place.scale / step))
            gtk.getFunction("gtk_widget_set_size_request").invokeVoid(args(web, units(place.pageWidth), units(place.pageHeight)))
            gtk.getFunction("gtk_layout_move").invokeVoid(args(layout, web, units(place.pageX), units(place.pageY)))
            gtk.getFunction("gtk_window_resize").invokeVoid(args(clip, units(place.width).coerceAtLeast(1), units(place.height).coerceAtLeast(1)))
            gtk.getFunction("gtk_window_move").invokeVoid(args(clip, units(place.x), units(place.y)))
            gtk.getFunction("gtk_widget_show_all").invokeVoid(args(clip))
            if (fresh) load(web)
        }

        private fun create(): Pointer? {
            val clip = gtk.getFunction("gtk_window_new").invokePointer(args(GTK_WINDOW_POPUP)) ?: return null
            // unlike the other containers, a layout asks for no room for what is in it
            val layout = gtk.getFunction("gtk_layout_new").invokePointer(args(null, null))
            val web = webkit.getFunction("webkit_web_view_new_with_context").invokePointer(args(context))
            val settings = webkit.getFunction("webkit_web_view_get_settings").invokePointer(args(web))
            webkit.getFunction("webkit_settings_set_javascript_can_open_windows_automatically").invokeVoid(args(settings, 0))
            gtk.getFunction("gtk_layout_put").invokeVoid(args(layout, web, 0, 0))
            gtk.getFunction("gtk_container_add").invokeVoid(args(clip, layout))
            signals = listOf(connect(web, "decide-policy", decide), connect(web, "load-changed", loading), connect(web, "button-press-event", pressed))
            gtk.getFunction("gtk_widget_realize").invokeVoid(args(clip))
            val window = gtk.getFunction("gtk_widget_get_window").invokePointer(args(clip))
            xid = gdk.getFunction("gdk_x11_window_get_xid").invokeLong(args(window))
            display = gdk.getFunction("gdk_x11_get_default_xdisplay").invokePointer(args())
            x11.getFunction("XReparentWindow").invokeInt(args(display, NativeLong(xid), NativeLong(parent), 0, 0))
            // GTK lets go of both when the app's window, and ours in it, close before the page does
            listOf(clip, web).forEach { gobject.getFunction("g_object_ref").invokePointer(args(it)) }
            this.clip = clip; this.layout = layout; this.web = web
            return clip
        }

        private fun load(web: Pointer) {
            if (request.framed) webkit.getFunction("webkit_web_view_load_html").invokeVoid(args(web, iframePage(request.url).encodeToByteArray() + 0, FRAMED_BASE))
            else webkit.getFunction("webkit_web_view_load_uri").invokeVoid(args(web, request.url.encodeToByteArray() + 0))
        }

        /** A click in the page takes the keyboard from the app's window, which GTK by itself never does inside another one. */
        private val pressed = ButtonPress { _, _, _ ->
            guarded(Unit) {
                trapped {
                    val holder = NativeLongByReference()
                    x11.getFunction("XGetInputFocus").invokeInt(args(display, holder, IntByReference()))
                    if (holder.value.toLong() != xid) {
                        keyboardFrom = holder.value.toLong()
                        x11.getFunction("XSetInputFocus").invokeInt(args(display, NativeLong(xid), REVERT_TO_PARENT, NativeLong(0)))
                    }
                    web?.let { gtk.getFunction("gtk_widget_grab_focus").invokeVoid(args(it)) }
                }
            }
            0
        }

        private fun giveKeyboardBack() {
            val back = keyboardFrom.takeIf { it > 1L } ?: return
            keyboardFrom = 0L
            val holder = NativeLongByReference()
            x11.getFunction("XGetInputFocus").invokeInt(args(display, holder, IntByReference()))
            if (holder.value.toLong() == xid) x11.getFunction("XSetInputFocus").invokeInt(args(display, NativeLong(back), REVERT_TO_PARENT, NativeLong(0)))
        }

        private val decide = DecidePolicy { web, decision, type, _ ->
            guarded(1) {
                if (type == POLICY_RESPONSE) return@guarded 0
                val action = webkit.getFunction("webkit_navigation_policy_decision_get_navigation_action").invokePointer(args(decision))
                val uri = webkit.getFunction("webkit_navigation_action_get_request").invokePointer(args(action))
                val target = webkit.getFunction("webkit_uri_request_get_uri").invokePointer(args(uri))?.getString(0, "UTF-8").orEmpty()
                val gesture = webkit.getFunction("webkit_navigation_action_is_user_gesture").invokeInt(args(action)) != 0
                val follow = if (type == POLICY_NEW_WINDOW) {
                    if (gesture) request.openInBrowser(target)
                    false
                } else {
                    // WebKitGTK does not say whether this is the page or a frame in it, and stopping
                    // the page once it has left is too late: the request is already out. So
                    // [PageRequest.stayOn] holds the page's frames too.
                    val clicked = webkit.getFunction("webkit_navigation_action_get_navigation_type").invokeInt(args(action)) == LINK_CLICKED
                    request.follows(target, clicked, address(web))
                }
                if (follow) return@guarded 0
                webkit.getFunction("webkit_policy_decision_ignore").invokeVoid(args(decision))
                1
            }
        }

        private fun stays(target: String): Boolean =
            target == request.url || pageNavigation(target, request.stayOn, from = target) == PageNavigation.Follow

        /** Only hears of the page, never of a frame; its address is the new one once the load is committed. */
        private val loading = LoadChanged { web, event, _ ->
            guarded(Unit) {
                if (event == LOAD_COMMITTED) {
                    val at = address(web).orEmpty()
                    // it left some way that was not asked about: back to the page
                    if (!stays(at) && !(request.framed && at == FRAMED_BASE)) load(web)
                }
            }
        }

        private fun address(web: Pointer): String? = webkit.getFunction("webkit_web_view_get_uri").invokePointer(args(web))?.getString(0, "UTF-8")
    }

    /** GDK ends the program on an X error, such as a window of the app's that is already gone. */
    private inline fun trapped(action: () -> Unit) {
        val display = gdk.getFunction("gdk_display_get_default").invokePointer(args())
        gdk.getFunction("gdk_x11_display_error_trap_push").invokeVoid(args(display))
        try {
            action()
        } finally {
            gdk.getFunction("gdk_x11_display_error_trap_pop_ignored").invokeVoid(args(display))
        }
    }

    companion object {
        /** Null without WebKitGTK or an X server. */
        fun load(): LinuxWebEngine? {
            if (System.getenv("DISPLAY").isNullOrBlank()) return null
            return LinuxWebEngine(NativeLibrary.getInstance("libwebkit2gtk-4.1.so.0"))
        }

        private const val GTK_WINDOW_POPUP = 1
        private const val REVERT_TO_PARENT = 2
        private const val POLICY_NEW_WINDOW = 1
        private const val POLICY_RESPONSE = 2
        private const val LINK_CLICKED = 0
        private const val LOAD_COMMITTED = 2
        private const val FRAMED_BASE = "https://localhost/"
    }
}

private fun interface Idle : Callback {
    fun invoke(data: Pointer?): Int
}

private fun interface ButtonPress : Callback {
    fun invoke(widget: Pointer, event: Pointer?, data: Pointer?): Int
}

private fun interface DecidePolicy : Callback {
    fun invoke(web: Pointer, decision: Pointer, type: Int, data: Pointer?): Int
}

private fun interface LoadChanged : Callback {
    fun invoke(web: Pointer, event: Int, data: Pointer?)
}
