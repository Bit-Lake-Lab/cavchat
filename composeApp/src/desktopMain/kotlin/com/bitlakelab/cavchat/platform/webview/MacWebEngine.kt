package com.bitlakelab.cavchat.platform.webview

import com.bitlakelab.cavchat.platform.iframePage
import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Structure.FieldOrder
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

/**
 * `WKWebView` through the Objective-C runtime (no library of ours). A page is a plain `NSView` that
 * cuts it to the visible part, with the web view inside, on top of the window's content view.
 * AppKit is only touched on its main thread, through the main dispatch queue; nothing waits for it.
 */
internal class MacWebEngine private constructor() : WebEngine {
    /** One data store for the app's pages: they share their storage while the app runs, and none of it is written to disk. */
    private val dataStore by lazy { "WKWebsiteDataStore".cls.msg("nonPersistentDataStore")!!.msg("retain")!! }
    private val delegateClass by lazy(::makeDelegateClass)
    private val viewClass by lazy(::makeViewClass)

    override fun open(window: Long, request: PageRequest): NativePage = Page(Pointer(window), request)

    private inner class Page(private val window: Pointer, private val request: PageRequest) : NativePage, PageDelegate {
        private var clip: Pointer? = null
        private var web: Pointer? = null
        private var delegate: Pointer? = null
        private var closed = false
        private val next = AtomicReference<PagePlace?>()
        private val hidden = PagePlace(0, 0, 0, 0, 0, 0, 0, 0, 1.0)

        override fun place(place: PagePlace?) {
            // only the newest place matters: a burst of them while scrolling is one move
            if (next.getAndSet(place ?: hidden) == null) onMain { next.getAndSet(null)?.let(::move) }
        }

        override fun blur() = onMain(::giveKeyboardBack)

        override fun close() = onMain {
            closed = true
            giveKeyboardBack()
            web?.let {
                it.msg("setNavigationDelegate:", null)
                it.msg("setUIDelegate:", null)
                it.msg("stopLoading")
            }
            clip?.msg("removeFromSuperview")
            delegate?.let { delegates.remove(it) }
            listOf(web, clip, delegate).forEach { it?.msg("release") }
            web = null; clip = null; delegate = null
        }

        private fun move(place: PagePlace) {
            if (closed) return
            if (place === hidden) {
                giveKeyboardBack()
                clip?.msg("setHidden:", 1)
                return
            }
            val clip = clip ?: create() ?: return
            val s = place.scale
            val content = window.msg("contentView") ?: return
            // AppKit counts from the bottom; NSViewMinYMargin keeps the distance to the top when the window resizes
            clip.msg("setFrame:", rect(place.x / s, content.bounds().height - (place.y + place.height) / s, place.width / s, place.height / s))
            web?.msg("setFrame:", rect(place.pageX / s, (place.height - place.pageY - place.pageHeight) / s, place.pageWidth / s, place.pageHeight / s))
            clip.msg("setHidden:", 0)
        }

        private fun create(): Pointer? {
            val content = window.msg("contentView") ?: return null
            val config = "WKWebViewConfiguration".cls.msg("new")!!
            config.msg("setWebsiteDataStore:", dataStore)
            config.msg("preferences")!!.msg("setJavaScriptCanOpenWindowsAutomatically:", 0)
            val web = viewClass.msg("alloc")!!.msg("initWithFrame:configuration:", rect(0.0, 0.0, 1.0, 1.0), config)!!
            config.msg("release")
            val clip = "NSView".cls.msg("alloc")!!.msg("initWithFrame:", rect(0.0, 0.0, 1.0, 1.0))!!
            clip.msg("setWantsLayer:", 1)
            clip.msg("layer")?.msg("setMasksToBounds:", 1)
            clip.msg("setAutoresizingMask:", NS_VIEW_MIN_Y_MARGIN)
            clip.msg("addSubview:", web)
            val delegate = delegateClass.msg("new")!!
            delegates[delegate] = this
            web.msg("setNavigationDelegate:", delegate)
            web.msg("setUIDelegate:", delegate)
            content.msg("addSubview:", clip)
            this.web = web; this.clip = clip; this.delegate = delegate
            load(web)
            return clip
        }

        private fun load(web: Pointer) {
            val url = "NSURL".cls.msg("URLWithString:", nsString(request.url))
            when {
                request.framed -> web.msg("loadHTMLString:baseURL:", nsString(iframePage(request.url)), "NSURL".cls.msg("URLWithString:", nsString("https://localhost/")))
                url == null -> Unit
                request.url.startsWith("file:", ignoreCase = true) -> {
                    // the skill's folder: its page is in scripts/ and may use what is beside it
                    val folder = runCatching { File(java.net.URI(request.url)).parentFile.parentFile }.getOrNull() ?: return
                    web.msg("loadFileURL:allowingReadAccessToURL:", url, "NSURL".cls.msg("fileURLWithPath:", nsString(folder.path)))
                }
                else -> web.msg("loadRequest:", "NSURLRequest".cls.msg("requestWithURL:", url))
            }
        }

        /** The app's view takes the keyboard when the page, or something in it, has it. */
        private fun giveKeyboardBack() {
            val clip = clip ?: return
            val window = clip.msg("window") ?: return
            val holder = window.msg("firstResponder") ?: return
            if (holder.isKind("NSView") && holder.flag("isDescendantOf:", clip)) window.msg("makeFirstResponder:", window.msg("contentView"))
        }

        override fun mayGo(action: Pointer): Boolean {
            val target = action.url() ?: return false
            val frame = action.msg("targetFrame")
            val framed = frame != null && !frame.flag("isMainFrame")
            if (framed) return !target.startsWith("file:", ignoreCase = true) || current().orEmpty().startsWith("file:", ignoreCase = true)
            // the page the app wraps a framed address in
            if (request.framed && target == "https://localhost/") return true
            // no frame to go to: a new window, which openWindow answers
            if (frame == null) return true
            return request.follows(target, userClick = action.msg("navigationType") == null, from = current())
        }

        override fun openWindow(action: Pointer) {
            // scripts may not open windows by themselves (the preference above): the user clicked
            action.url()?.let(request::openInBrowser)
        }

        private fun current(): String? = web?.msg("URL")?.msg("absoluteString")?.text()

        private var dialogs = 0
        private var silenced = false

        override fun dialog(message: String, cancel: Boolean, input: String?): String? {
            if (silenced || closed) return null
            val alert = "NSAlert".cls.msg("new")!!
            try {
                alert.msg("setMessageText:", nsString(message))
                alert.msg("addButtonWithTitle:", nsString("OK"))
                if (cancel) alert.msg("addButtonWithTitle:", nsString("Cancel"))
                val field = input?.let {
                    "NSTextField".cls.msg("alloc")!!.msg("initWithFrame:", rect(0.0, 0.0, 260.0, 24.0))!!.also { f ->
                        f.msg("setStringValue:", nsString(it))
                        alert.msg("setAccessoryView:", f)
                        f.msg("release")
                    }
                }
                // a page that keeps asking can be told to stop, as in a browser
                val again = ++dialogs > 1
                if (again) alert.msg("setShowsSuppressionButton:", 1)
                val ok = Pointer.nativeValue(alert.msg("runModal")) == NS_ALERT_FIRST_BUTTON
                if (again) silenced = alert.msg("suppressionButton")?.msg("state") != null
                return if (ok) field?.msg("stringValue")?.text().orEmpty() else null
            } finally {
                alert.msg("release")
            }
        }

        override fun chooseFiles(many: Boolean): Pointer? {
            val panel = "NSOpenPanel".cls.msg("openPanel") ?: return null
            panel.msg("setAllowsMultipleSelection:", if (many) 1 else 0)
            return if (Pointer.nativeValue(panel.msg("runModal")) == 1L) panel.msg("URLs") else null
        }
    }

    companion object {
        fun load(): MacWebEngine? {
            NativeLibrary.getInstance("/System/Library/Frameworks/WebKit.framework/WebKit")
            return MacWebEngine().takeIf { ObjC.lookUp("WKWebView") != null }
        }

        private const val NS_VIEW_MIN_Y_MARGIN = 8L
        private const val NS_ALERT_FIRST_BUTTON = 1000L
    }
}

/** What a page's delegate (WKNavigationDelegate, WKUIDelegate) asks, on the main thread. */
private interface PageDelegate {
    fun mayGo(action: Pointer): Boolean
    fun openWindow(action: Pointer)

    /** Shows a script's alert, confirm ([cancel]) or prompt ([input] is its text): what was typed, or null when cancelled. */
    fun dialog(message: String, cancel: Boolean, input: String?): String?

    /** An NSArray of the files' NSURLs; null when cancelled. */
    fun chooseFiles(many: Boolean): Pointer?
}

private val delegates = ConcurrentHashMap<Pointer, PageDelegate>()

// ---- the Objective-C runtime ----

@FieldOrder("x", "y", "width", "height")
internal open class CGRect : Structure() {
    @JvmField var x = 0.0
    @JvmField var y = 0.0
    @JvmField var width = 0.0
    @JvmField var height = 0.0

    class ByValue : CGRect(), Structure.ByValue
}

private fun rect(x: Double, y: Double, width: Double, height: Double) =
    CGRect.ByValue().also { it.x = x; it.y = y; it.width = width; it.height = height }

private object ObjC {
    val lib: NativeLibrary = NativeLibrary.getInstance("objc")
    val send: Function = lib.getFunction("objc_msgSend")
    private val sendSuper: Function = lib.getFunction("objc_msgSendSuper")
    private val selectors = ConcurrentHashMap<String, Pointer>()
    private val classes = ConcurrentHashMap<String, Pointer>()

    fun selector(name: String): Pointer = selectors.getOrPut(name) { lib.getFunction("sel_registerName").invokePointer(args(name)) }

    fun lookUp(name: String): Pointer? = lib.getFunction("objc_getClass").invokePointer(args(name))

    fun cls(name: String): Pointer = classes.getOrPut(name) { lookUp(name) ?: error("no Objective-C class $name") }

    /** A subclass of [parent] with [methods] (selector to its type encoding and code), which must stay referenced. */
    fun subclass(parent: String, name: String, protocols: List<String>, methods: List<Triple<String, String, Callback>>): Pointer {
        val c = lib.getFunction("objc_allocateClassPair").invokePointer(args(cls(parent), name, 0L)) ?: error("class $name exists")
        protocols.forEach { p ->
            lib.getFunction("objc_getProtocol").invokePointer(args(p))?.let { lib.getFunction("class_addProtocol").invokeInt(args(c, it)) }
        }
        methods.forEach { (sel, types, code) -> lib.getFunction("class_addMethod").invokeInt(args(c, selector(sel), code, types)) }
        lib.getFunction("objc_registerClassPair").invokeVoid(args(c))
        return c
    }

    @FieldOrder("receiver", "superClass")
    class Super(@JvmField var receiver: Pointer?, @JvmField var superClass: Pointer?) : Structure()

    fun sendSuper(self: Pointer, parent: String, sel: Pointer, vararg args: Any?): Int =
        sendSuper.invokeInt(args(Super(self, cls(parent)), sel, *args))
}

private val String.cls: Pointer get() = ObjC.cls(this)

/** Sends [selector]; the answer as a pointer-sized word (null is zero, so also NO and nil). */
private fun Pointer.msg(selector: String, vararg args: Any?): Pointer? = ObjC.send.invokePointer(args(this, ObjC.selector(selector), *args))

/** Sends [selector], which answers a BOOL: only its low byte counts. */
private fun Pointer.flag(selector: String, vararg args: Any?): Boolean =
    ObjC.send.invokeInt(args(this, ObjC.selector(selector), *args)) and 0xff != 0

private fun Pointer.isKind(name: String): Boolean = flag("isKindOfClass:", name.cls)

private fun Pointer.bounds(): CGRect {
    // x86-64 returns a struct this big through a variant of its own
    val f = if (System.getProperty("os.arch") == "x86_64") ObjC.lib.getFunction("objc_msgSend_stret") else ObjC.send
    return f.invoke(CGRect.ByValue::class.java, args(this, ObjC.selector("bounds"))) as CGRect
}

private fun nsString(s: String): Pointer {
    // length and bytes, for a text with a NUL in it
    val utf8 = s.encodeToByteArray()
    return "NSString".cls.msg("alloc")!!.msg("initWithBytes:length:encoding:", utf8, utf8.size.toLong(), 4L)!!.msg("autorelease")!!
}

private fun Pointer.text(): String? = msg("UTF8String")?.getString(0, "UTF-8")

/** A WKNavigationAction's address. */
private fun Pointer.url(): String? = msg("request")?.msg("URL")?.msg("absoluteString")?.text()

/** Calls the Objective-C block at this pointer: its code is its third word. */
private fun Pointer.callBlock(vararg args: Any?) = Function.getFunction(getPointer(16)).invokeVoid(args(this, *args))

// ---- the main thread ----

private fun interface DispatchWork : Callback {
    fun invoke(context: Pointer?)
}

private val mainWork = ConcurrentLinkedQueue<() -> Unit>()
private val system = NativeLibrary.getInstance("System")
private val dispatch = system.getFunction("dispatch_async_f")
private val mainQueue = system.getGlobalVariableAddress("_dispatch_main_q")
private val runNext = DispatchWork { guarded(Unit) { mainWork.poll()?.invoke() } }

private fun onMain(work: () -> Unit) {
    mainWork.add(work)
    dispatch.invokeVoid(args(mainQueue, null, runNext))
}

// ---- the delegate and the view classes ----

private fun interface Method2 : Callback {
    fun invoke(self: Pointer, sel: Pointer, web: Pointer?, action: Pointer?, handler: Pointer)
}

private fun interface CreateWindow : Callback {
    fun invoke(self: Pointer, sel: Pointer, web: Pointer?, config: Pointer?, action: Pointer?, features: Pointer?): Pointer?
}

private fun interface Method3 : Callback {
    fun invoke(self: Pointer, sel: Pointer, web: Pointer?, message: Pointer?, frame: Pointer?, handler: Pointer)
}

private fun interface Method4 : Callback {
    fun invoke(self: Pointer, sel: Pointer, web: Pointer?, message: Pointer?, text: Pointer?, frame: Pointer?, handler: Pointer)
}

private fun interface KeyEquivalent : Callback {
    fun invoke(self: Pointer, sel: Pointer, event: Pointer): Byte
}

/** Every callback the classes point at, kept for the life of the app. */
private val kept = mutableListOf<Callback>()

private fun method(sel: String, types: String, code: Callback) = Triple(sel, types, code).also { kept += code }

private fun makeDelegateClass(): Pointer = ObjC.subclass(
    "NSObject", "CavChatPageDelegate", listOf("WKNavigationDelegate", "WKUIDelegate"),
    listOf(
        method("webView:decidePolicyForNavigationAction:decisionHandler:", "v@:@@@?", Method2 { self, _, _, action, decide ->
            decide.callBlock(guarded(0L) { if (action != null && delegates[self]?.mayGo(action) == true) 1L else 0L })
        }),
        method("webView:createWebViewWithConfiguration:forNavigationAction:windowFeatures:", "@@:@@@@", CreateWindow { self, _, _, _, action, _ ->
            guarded(Unit) { if (action != null) delegates[self]?.openWindow(action) }
            null
        }),
        method("webView:runJavaScriptAlertPanelWithMessage:initiatedByFrame:completionHandler:", "v@:@@@@?", Method3 { self, _, _, message, _, done ->
            guarded(Unit) { delegates[self]?.dialog(message?.text().orEmpty(), cancel = false, input = null) }
            done.callBlock()
        }),
        method("webView:runJavaScriptConfirmPanelWithMessage:initiatedByFrame:completionHandler:", "v@:@@@@?", Method3 { self, _, _, message, _, done ->
            done.callBlock(guarded(0) { if (delegates[self]?.dialog(message?.text().orEmpty(), cancel = true, input = null) != null) 1 else 0 })
        }),
        method("webView:runJavaScriptTextInputPanelWithPrompt:defaultText:initiatedByFrame:completionHandler:", "v@:@@@@@?", Method4 { self, _, _, prompt, text, _, done ->
            done.callBlock(guarded(null) { delegates[self]?.dialog(prompt?.text().orEmpty(), cancel = true, input = text?.text().orEmpty())?.let(::nsString) })
        }),
        method("webView:runOpenPanelWithParameters:initiatedByFrame:completionHandler:", "v@:@@@@?", Method3 { self, _, _, parameters, _, done ->
            done.callBlock(guarded(null) { delegates[self]?.chooseFiles(parameters?.flag("allowsMultipleSelection") == true) })
        }),
    ),
)

/**
 * A `WKWebView` with the editing shortcuts: they come from an app's Edit menu, which a Compose app
 * does not have, so ⌘C, ⌘V, ⌘X, ⌘A and ⌘Z would do nothing in a page.
 */
private fun makeViewClass(): Pointer = ObjC.subclass(
    "WKWebView", "CavChatWebView", emptyList(),
    listOf(
        method("performKeyEquivalent:", "c@:@", KeyEquivalent { self, sel, event ->
            guarded(0) {
                if (ObjC.sendSuper(self, "WKWebView", sel, event) and 0xff != 0) return@guarded 1
                val holder = self.msg("window")?.msg("firstResponder")
                if (holder == null || !holder.isKind("NSView") || !holder.flag("isDescendantOf:", self)) return@guarded 0
                val command = when (modifiers(event) to event.msg("charactersIgnoringModifiers")?.text()?.lowercase()) {
                    COMMAND to "c" -> "copy:"
                    COMMAND to "v" -> "paste:"
                    COMMAND to "x" -> "cut:"
                    COMMAND to "a" -> "selectAll:"
                    COMMAND to "z" -> "undo:"
                    COMMAND or SHIFT to "z" -> "redo:"
                    else -> return@guarded 0
                }
                if ("NSApplication".cls.msg("sharedApplication")!!.flag("sendAction:to:from:", ObjC.selector(command), null, self)) 1 else 0
            }
        }),
    ),
)

private const val SHIFT = 1L shl 17
private const val COMMAND = 1L shl 20

/** Shift, control, option and command of an NSEvent. */
private fun modifiers(event: Pointer): Long = Pointer.nativeValue(event.msg("modifierFlags")) and (0xFL shl 17)
