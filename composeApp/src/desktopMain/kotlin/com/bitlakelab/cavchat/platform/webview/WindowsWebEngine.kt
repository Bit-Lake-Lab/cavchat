package com.bitlakelab.cavchat.platform.webview

import com.bitlakelab.cavchat.platform.PageNavigation
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.platform.iframePage
import com.bitlakelab.cavchat.platform.pageNavigation
import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Structure.FieldOrder
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import org.koin.mp.KoinPlatform
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * WebView2 (Edge's engine, part of Windows 11 and of an updated Windows 10) through its COM
 * interfaces, found by Microsoft's `WebView2Loader.dll`, which the app carries in its resources.
 *
 * A thread of ours owns the views and runs their messages: a page is a child window of the app's
 * that cuts it to the visible part, with the web view inside. Nothing waits for that thread.
 */
internal class WindowsWebEngine private constructor(private val loader: NativeLibrary, private val profile: File) : WebEngine {
    private val work = ConcurrentLinkedQueue<() -> Unit>()
    private var desk: Pointer? = null
    private val windowProc = WindowProc { window, message, w, l ->
        if (message == WM_WORK) {
            while (true) { val next = work.poll() ?: break; guarded(Unit) { next() } }
            0L
        } else {
            user32("DefWindowProcW").invokeLong(args(window, message, w, l))
        }
    }

    private val started by lazy {
        val ready = CountDownLatch(1)
        thread(name = "webview2", isDaemon = true) {
            try {
                NativeLibrary.getInstance("ole32").getFunction("CoInitializeEx").invokeInt(args(null, COINIT_APARTMENTTHREADED))
                val module = NativeLibrary.getInstance("kernel32").getFunction("GetModuleHandleW").invokePointer(args(null))
                val name = Memory((CLASS.length + 1) * 2L).apply { setWideString(0, CLASS) }
                user32("RegisterClassExW").invokeInt(args(WindowClass().also { it.proc = windowProc; it.module = module; it.name = name }))
                desk = createWindow(0, HWND_MESSAGE)
            } finally {
                ready.countDown()
            }
            val message = Memory(48)
            while (user32("GetMessageW").invokeInt(args(message, null, 0, 0)) > 0) {
                user32("TranslateMessage").invokeInt(args(message))
                user32("DispatchMessageW").invokeLong(args(message))
            }
        }
        ready.await()
    }

    private fun onThread(action: () -> Unit) {
        started
        work.add(action)
        user32("PostMessageW").invokeInt(args(desk, WM_WORK, 0L, 0L))
    }

    private fun createWindow(style: Int, parent: Pointer?): Pointer? =
        user32("CreateWindowExW").invokePointer(args(0, WString(CLASS), WString(""), style, 0, 0, 1, 1, parent, null, null, null))

    // ---- WebView2's environment: one for the app, made with the first page ----

    private var environment: Com? = null
    private var waiting: MutableList<(Com?) -> Unit>? = null

    private fun withEnvironment(then: (Com?) -> Unit) {
        environment?.let { return then(it) }
        waiting?.let { it += then; return }
        val queue = mutableListOf(then).also { waiting = it }
        val made = { env: Com? ->
            environment = env
            waiting = null
            queue.forEach { it(env) }
        }
        val hr = loader.getFunction("CreateCoreWebView2EnvironmentWithOptions").invokeInt(
            args(null, WString(profile.path), null, ComHandler("4e8a3389-c9d8-4bd2-b6b5-124fee6cc14d") { _, env -> made(env?.let(::Com)?.also { it.addRef() }) }.pointer),
        )
        if (hr < 0) made(null)
    }

    override fun open(window: Long, request: PageRequest): NativePage = Page(Pointer(window), request)

    private inner class Page(private val parent: Pointer, private val request: PageRequest) : NativePage {
        private var clip: Pointer? = null
        private var controller: Com? = null
        private var web: Com? = null
        private var closed = false
        private var last: PagePlace? = null
        private val next = AtomicReference<PagePlace?>()
        private val hidden = PagePlace(0, 0, 0, 0, 0, 0, 0, 0, 1.0)

        // the handlers WebView2 holds a pointer to, for as long as the page lives
        private val handlers = mutableListOf<ComHandler>()

        override fun place(place: PagePlace?) {
            if (next.getAndSet(place ?: hidden) == null) onThread { next.getAndSet(null)?.let(::move) }
        }

        override fun blur() = onThread(::giveKeyboardBack)

        override fun close() = onThread {
            closed = true
            giveKeyboardBack()
            web?.release()
            controller?.let { it.call(CONTROLLER_CLOSE); it.release() }
            clip?.let { user32("DestroyWindow").invokeInt(args(it)) }
            web = null; controller = null; clip = null
        }

        private fun move(place: PagePlace) {
            if (closed) return
            if (place === hidden) {
                giveKeyboardBack()
                clip?.let { user32("ShowWindow").invokeInt(args(it, 0)) }
                controller?.call(CONTROLLER_PUT_IS_VISIBLE, 0)
                last = null
                return
            }
            val clip = clip ?: create() ?: return
            last = place
            user32("SetWindowPos").invokeInt(args(clip, HWND_TOP, place.x, place.y, place.width, place.height, SWP_NOACTIVATE or SWP_SHOWWINDOW))
            fit()
        }

        private fun fit() {
            val place = last ?: return
            val controller = controller ?: return
            controller.call(CONTROLLER_PUT_BOUNDS, WinRect.ByValue().also {
                it.left = place.pageX; it.top = place.pageY; it.right = place.pageX + place.pageWidth; it.bottom = place.pageY + place.pageHeight
            })
            controller.call(CONTROLLER_PUT_IS_VISIBLE, 1)
        }

        private fun create(): Pointer? {
            val clip = createWindow(WS_CHILD or WS_CLIPCHILDREN or WS_CLIPSIBLINGS, parent) ?: return null
            this.clip = clip
            withEnvironment { env ->
                if (closed || env == null) return@withEnvironment
                val done = handler("6c4819f3-c9b7-4260-8127-c9f5bde7f68c") { _, made -> if (made != null) attach(Com(made)) }
                val options = privateOptions(env)
                if (options != null) {
                    env.query(ENVIRONMENT_10)?.let { env10 ->
                        env10.call(ENVIRONMENT_10_CREATE_WITH_OPTIONS, clip, options.pointer, done)
                        env10.release()
                    }
                    options.release()
                } else {
                    env.call(ENVIRONMENT_CREATE_CONTROLLER, clip, done)
                }
            }
            return clip
        }

        /** Options for a page that leaves nothing on the disk; null for a runtime too old to have them. */
        private fun privateOptions(env: Com): Com? {
            val env10 = env.query(ENVIRONMENT_10) ?: return null
            val options = env10.get(ENVIRONMENT_10_CREATE_OPTIONS)
            env10.release()
            options?.call(OPTIONS_PUT_IN_PRIVATE, 1)
            return options
        }

        private fun attach(made: Com) {
            if (closed) {
                made.call(CONTROLLER_CLOSE)
                return
            }
            made.addRef()
            controller = made
            val web = made.get(CONTROLLER_GET_WEB) ?: return
            this.web = web
            web.get(WEB_GET_SETTINGS)?.let { settings ->
                // no way from the page to the app
                settings.call(SETTINGS_PUT_WEB_MESSAGE, 0)
                settings.call(SETTINGS_PUT_HOST_OBJECTS, 0)
                settings.call(SETTINGS_PUT_DEV_TOOLS, 0)
                settings.release()
            }
            val token = Memory(8)
            var own = request.framed
            web.call(WEB_ADD_NAVIGATION_STARTING, handler("9adbe429-f36d-432b-9ddc-f8881fbd76e3") { _, args ->
                val going = Com(args ?: return@handler)
                val target = going.text(NAVIGATION_GET_URI).orEmpty()
                // the page the app wraps a framed address in, given as text, is the first to load
                if (own) own = false
                else if (!request.follows(target, going.int(NAVIGATION_GET_USER_INITIATED) != 0, web.text(WEB_GET_SOURCE))) going.call(NAVIGATION_PUT_CANCEL, 1)
            }, token)
            web.call(WEB_ADD_NEW_WINDOW, handler("d4c185fe-c81c-4989-97af-2d3fa7ab5651") { _, args ->
                val asked = Com(args ?: return@handler)
                asked.call(NEW_WINDOW_PUT_HANDLED, 1)
                if (asked.int(NEW_WINDOW_GET_USER_INITIATED) != 0) asked.text(NEW_WINDOW_GET_URI)?.let(request::openInBrowser)
            }, token)
            if (request.stayOn != null) holdRequests(web, token)
            fit()
            if (request.framed) web.call(WEB_NAVIGATE_TO_STRING, WString(iframePage(request.url)))
            else web.call(WEB_NAVIGATE, WString(request.url))
        }

        /**
         * Cancelling a navigation comes too late: its request is already out. A page (or a frame in
         * one, which is asked about here the same way) from outside [PageRequest.stayOn] gets an
         * empty answer of ours, and nothing is sent.
         */
        private fun holdRequests(web: Com, token: Pointer) {
            web.call(WEB_ADD_RESOURCE_REQUESTED, handler("ab00b74c-15f1-4646-80e8-e76341d25d71") { _, args ->
                val asked = Com(args ?: return@handler)
                val asking = asked.get(RESOURCE_GET_REQUEST) ?: return@handler
                val target = asking.text(REQUEST_GET_URI).orEmpty()
                asking.release()
                if (target == request.url || pageNavigation(target, request.stayOn) == PageNavigation.Follow) return@handler
                val nothing = PointerByReference()
                environment?.call(ENVIRONMENT_CREATE_RESPONSE, null, 204, WString("No Content"), WString(""), nothing)
                nothing.value?.let(::Com)?.let { asked.call(RESOURCE_PUT_RESPONSE, it.pointer); it.release() }
            }, token)
            web.call(WEB_ADD_RESOURCE_FILTER, WString("*"), RESOURCE_DOCUMENT)
        }

        private fun handler(iid: String, invoke: (Pointer?, Pointer?) -> Unit): Pointer = ComHandler(iid, invoke).also { handlers += it }.pointer

        /** The app's window takes the keyboard when the page has it. */
        private fun giveKeyboardBack() {
            val clip = clip ?: return
            // the page's own window is in another process, attached to this thread's input
            val focus = user32("GetFocus").invokePointer(args()) ?: return
            if (user32("IsChild").invokeInt(args(clip, focus)) != 0 || focus == clip) user32("SetFocus").invokePointer(args(parent))
        }
    }

    companion object {
        /** Null without the WebView2 runtime (or the loader, in a build not made on Windows). */
        fun load(): WindowsWebEngine? {
            val file = File(System.getProperty("compose.application.resources.dir") ?: return null, "WebView2Loader.dll")
            if (!file.isFile) return null
            val loader = NativeLibrary.getInstance(file.path)
            val version = PointerByReference()
            val hr = loader.getFunction("GetAvailableCoreWebView2BrowserVersionString").invokeInt(args(null, version))
            if (hr < 0 || version.value == null) return null
            NativeLibrary.getInstance("ole32").getFunction("CoTaskMemFree").invokeVoid(args(version.value))
            // where the engine keeps its files: beside the program by default, which nobody can write to
            val profile = File(KoinPlatform.getKoin().get<Platform>().dataDir, "webview2")
            return WindowsWebEngine(loader, profile)
        }

        private const val CLASS = "CavChatWebPage"
        private const val WM_WORK = 0x8001
        private const val COINIT_APARTMENTTHREADED = 2
        private const val WS_CHILD = 0x40000000
        private const val WS_CLIPSIBLINGS = 0x04000000
        private const val WS_CLIPCHILDREN = 0x02000000
        private const val SWP_NOACTIVATE = 0x10
        private const val SWP_SHOWWINDOW = 0x40
        private val HWND_TOP: Pointer? = null
        private val HWND_MESSAGE = Pointer(-3)

        // places in the interfaces' tables (WebView2.h, SDK 1.0.4443.33)
        private const val ENVIRONMENT_10 = "ee0eb9df-6f12-46ce-b53f-3f47b9c928e0"
        private const val ENVIRONMENT_CREATE_CONTROLLER = 3
        private const val ENVIRONMENT_CREATE_RESPONSE = 4
        private const val ENVIRONMENT_10_CREATE_OPTIONS = 20
        private const val ENVIRONMENT_10_CREATE_WITH_OPTIONS = 21
        private const val OPTIONS_PUT_IN_PRIVATE = 6
        private const val CONTROLLER_PUT_IS_VISIBLE = 4
        private const val CONTROLLER_PUT_BOUNDS = 6
        private const val CONTROLLER_CLOSE = 24
        private const val CONTROLLER_GET_WEB = 25
        private const val WEB_GET_SETTINGS = 3
        private const val WEB_GET_SOURCE = 4
        private const val WEB_NAVIGATE = 5
        private const val WEB_NAVIGATE_TO_STRING = 6
        private const val WEB_ADD_NAVIGATION_STARTING = 7
        private const val WEB_ADD_NEW_WINDOW = 44
        private const val WEB_ADD_RESOURCE_REQUESTED = 55
        private const val WEB_ADD_RESOURCE_FILTER = 57
        private const val RESOURCE_DOCUMENT = 1
        private const val RESOURCE_GET_REQUEST = 3
        private const val RESOURCE_PUT_RESPONSE = 5
        private const val REQUEST_GET_URI = 3
        private const val SETTINGS_PUT_WEB_MESSAGE = 6
        private const val SETTINGS_PUT_DEV_TOOLS = 12
        private const val SETTINGS_PUT_HOST_OBJECTS = 16
        private const val NAVIGATION_GET_URI = 3
        private const val NAVIGATION_GET_USER_INITIATED = 4
        private const val NAVIGATION_PUT_CANCEL = 8
        private const val NEW_WINDOW_GET_URI = 3
        private const val NEW_WINDOW_PUT_HANDLED = 6
        private const val NEW_WINDOW_GET_USER_INITIATED = 8
    }
}

private val user32Library by lazy { NativeLibrary.getInstance("user32") }

private fun user32(name: String): Function = user32Library.getFunction(name)

private fun interface WindowProc : Callback {
    fun invoke(window: Pointer?, message: Int, w: Long, l: Long): Long
}

/** WNDCLASSEXW. */
@FieldOrder("size", "style", "proc", "classExtra", "windowExtra", "module", "icon", "cursor", "background", "menu", "name", "smallIcon")
internal class WindowClass : Structure() {
    @JvmField var size = 80
    @JvmField var style = 0
    @JvmField var proc: Callback? = null
    @JvmField var classExtra = 0
    @JvmField var windowExtra = 0
    @JvmField var module: Pointer? = null
    @JvmField var icon: Pointer? = null
    @JvmField var cursor: Pointer? = null
    @JvmField var background: Pointer? = null
    @JvmField var menu: Pointer? = null
    @JvmField var name: Pointer? = null
    @JvmField var smallIcon: Pointer? = null
}

@FieldOrder("left", "top", "right", "bottom")
internal open class WinRect : Structure() {
    @JvmField var left = 0
    @JvmField var top = 0
    @JvmField var right = 0
    @JvmField var bottom = 0

    class ByValue : WinRect(), Structure.ByValue
}

/** A COM object: its methods are called by their place in its table. */
private class Com(val pointer: Pointer) {
    fun call(method: Int, vararg args: Any?): Int =
        Function.getFunction(pointer.getPointer(0).getPointer(method * 8L)).invokeInt(args(pointer, *args))

    fun addRef() = call(1)
    fun release() = call(2)

    fun query(iid: String): Com? {
        val out = PointerByReference()
        return if (call(0, guid(iid), out) >= 0) out.value?.let(::Com) else null
    }

    /** What a method answers through its only parameter: an object, a BOOL or a text it allocated. */
    fun get(method: Int): Com? {
        val out = PointerByReference()
        return if (call(method, out) >= 0) out.value?.let(::Com) else null
    }

    fun int(method: Int): Int = IntByReference().also { call(method, it) }.value

    fun text(method: Int): String? {
        val out = PointerByReference()
        if (call(method, out) < 0) return null
        val text = out.value ?: return null
        return text.getWideString(0).also { NativeLibrary.getInstance("ole32").getFunction("CoTaskMemFree").invokeVoid(args(text)) }
    }
}

/** A GUID in memory: three little-endian numbers and eight bytes. */
private fun guid(text: String): Memory = Memory(16).apply {
    val hex = text.replace("-", "")
    setInt(0, hex.substring(0, 8).toLong(16).toInt())
    setShort(4, hex.substring(8, 12).toInt(16).toShort())
    setShort(6, hex.substring(12, 16).toInt(16).toShort())
    for (i in 0 until 8) setByte(8L + i, hex.substring(16 + i * 2, 18 + i * 2).toInt(16).toByte())
}

private fun interface QueryInterface : Callback {
    fun invoke(self: Pointer, iid: Pointer, out: Pointer): Int
}

private fun interface RefCount : Callback {
    fun invoke(self: Pointer): Int
}

private fun interface Invoke : Callback {
    fun invoke(self: Pointer, first: Pointer?, second: Pointer?): Int
}

/**
 * One of WebView2's callback interfaces ([iid]), all made of `Invoke` with two parameters.
 * The engine's references are counted so that the object outlives them.
 */
private class ComHandler(iid: String, private val run: (Pointer?, Pointer?) -> Unit) {
    private var references = 0
    private val iids = listOf(guid(iid), guid("00000000-0000-0000-c000-000000000046")).map { it.getByteArray(0, 16) }
    private val query = QueryInterface { self, asked, out ->
        if (iids.any { it.contentEquals(asked.getByteArray(0, 16)) }) {
            out.setPointer(0, self)
            add.invoke(self)
            S_OK
        } else {
            out.setPointer(0, null)
            E_NOINTERFACE
        }
    }
    private val add: RefCount = RefCount { synchronized(alive) { alive += this; ++references } }
    private val drop = RefCount { synchronized(alive) { (--references).also { if (it == 0) alive -= this } } }
    private val invoke = Invoke { _, first, second ->
        guarded(Unit) { run(first, second) }
        S_OK
    }
    private val table = Memory(32).apply {
        listOf(query, add, drop, invoke).forEachIndexed { i, code ->
            setPointer(i * 8L, com.sun.jna.CallbackReference.getFunctionPointer(code))
        }
    }
    val pointer: Memory = Memory(8).apply { setPointer(0, table) }

    private companion object {
        const val S_OK = 0
        const val E_NOINTERFACE = 0x80004002.toInt()
        val alive = mutableSetOf<ComHandler>()
    }
}
