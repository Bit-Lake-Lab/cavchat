package com.bitlakelab.cavchat.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.TestPlatform
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.awt.Dimension
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [WebPage] on this computer's own web engine, in a window that opens on the screen: a page from a
 * server of the test's, which tells the server what it sees. Run with CAVCHAT_WEBVIEW_TEST=1 (and
 * CAVCHAT_WINDOWS_WEBVIEW=1 on Windows);
 * CAVCHAT_WEBVIEW_SHOTS names a folder for pictures of the window, and
 * CAVCHAT_WEBVIEW_INPUT=0 leaves out the clicks and the typing (a locked screen takes none).
 */
class WebPageLiveTest {
    private val hits = ConcurrentHashMap<String, String>()
    private val beats = ConcurrentLinkedQueue<Pair<Long, String>>()
    private val opened = ConcurrentLinkedQueue<String>()

    // what the page is asked to do next: it asks for it with every beat
    @Volatile private var order = ""

    private var page by mutableStateOf(true)
    private var menu by mutableStateOf(false)
    private var dialog by mutableStateOf(false)
    private var covered by mutableStateOf(false)
    private var cardHeight by mutableStateOf(320)
    private var typed by mutableStateOf("")
    private val list = LazyListState()

    private val input = System.getenv("CAVCHAT_WEBVIEW_INPUT") != "0"

    private val html = """
        <!DOCTYPE html><html><body style="margin:0;background:#0a7d4f;color:white;font:16px sans-serif">
        <a id="out" href="http://localhost:PORT/elsewhere" style="position:absolute;left:0;top:0;width:200px;height:60px;background:#c33">out</a>
        <a id="blank" target="_blank" href="http://localhost:PORT/window" style="position:absolute;left:0;top:80px;width:200px;height:60px;background:#36c">blank</a>
        <input id="text" style="position:absolute;left:0;top:160px;width:200px;height:40px">
        <script>
        setInterval(async () => {
          const q = new URLSearchParams({w: innerWidth, h: innerHeight, hidden: document.hidden, text: document.getElementById('text').value});
          const order = await (await fetch('/beat?' + q)).text();
          if (order) eval(order);
        }, 100);
        </script></body></html>
    """.trimIndent()

    private fun serve(): HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        createContext("/") { x ->
            val path = x.requestURI.path
            hits[path] = x.requestURI.rawQuery.orEmpty()
            val body = when (path) {
                "/beat" -> {
                    beats += System.nanoTime() to x.requestURI.query
                    order.also { order = "" }
                }
                "/" -> html.replace("PORT", address.port.toString())
                else -> "<!DOCTYPE html>$path"
            }.encodeToByteArray()
            x.responseHeaders.add("Content-Type", "text/html")
            x.sendResponseHeaders(200, body.size.toLong().takeIf { it > 0 } ?: -1)
            x.responseBody.use { it.write(body) }
        }
        start()
    }

    private fun waitFor(what: String, seconds: Int = 20, check: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!check()) {
            assertTrue(System.nanoTime() < end, "$what: not in $seconds s; last beat ${beats.lastOrNull()?.second}, opened $opened, hits ${hits.keys}")
            Thread.sleep(50)
        }
        println("ok: $what")
    }

    private fun beat(): Map<String, String> = beats.lastOrNull()?.second.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }

    /** The page still runs, or not, half a second from now. */
    private fun alive(): Boolean {
        Thread.sleep(300)
        val since = System.nanoTime()
        Thread.sleep(700)
        return beats.any { it.first > since }
    }

    @Test
    fun aPageOnTheSystemsEngine() {
        assumeTrue(System.getenv("CAVCHAT_WEBVIEW_TEST") == "1")
        val server = serve()
        val base = "http://127.0.0.1:${server.address.port}/"
        val shots = System.getenv("CAVCHAT_WEBVIEW_SHOTS")?.let(::File)?.apply { mkdirs() }
        startKoin {
            modules(module { single<Platform> { TestPlatform() }; single<PlatformActions> { object : PlatformActions { override fun openUrl(url: String): Boolean { opened += url; return true } } } })
        }
        lateinit var window: ComposeWindow
        SwingUtilities.invokeAndWait {
            window = ComposeWindow().apply {
                title = "WebPage"
                size = Dimension(700, 700)
                setLocation(80, 80)
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalWebPagesCovered provides covered) {
                            Column {
                                Box(Modifier.height(80.dp)) {
                                    OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth())
                                    DropdownMenu(menu, { menu = false }) { repeat(8) { Text("Item $it", Modifier.padding(12.dp)) } }
                                }
                                LazyColumn(state = list) {
                                    item { if (page && inlineWebViews) WebPage(base, Modifier.fillMaxWidth().height(cardHeight.dp), stayOn = base) }
                                    items(20) { Text("Line $it", Modifier.fillMaxWidth().height(60.dp)) }
                                }
                            }
                            if (dialog) AlertDialog({ dialog = false }, { Text("OK") }, text = { Text("Over the page") })
                        }
                    }
                }
                isVisible = true
                toFront()
            }
        }
        val screen = Screen(window)
        fun shot(name: String) = screen.picture()?.let { p -> shots?.let { ImageIO.write(p, "png", File(it, "$name.png")) } }
        try {
            assertTrue(inlineWebViews, "no web engine here")
            waitFor("the page runs its script") { beats.isNotEmpty() }
            waitFor("its size is the card's") { abs(beat()["h"]!!.toDouble() - 320) <= 1 && abs(beat()["w"]!!.toDouble() - screen.contentWidth) <= 2 }
            Thread.sleep(500)
            shot("1-shown")

            for ((what, script) in listOf(
                "another address" to "location.href = 'http://localhost:${server.address.port}/scripted'",
                "a file" to "location.href = 'file:///etc/hosts'",
                "a window of its own" to "window.open('http://localhost:${server.address.port}/popup')",
            )) {
                order = script
                waitFor("the script tried $what") { order.isEmpty() }
                assertTrue(alive(), "the page left for $what")
            }
            assertEquals(emptySet(), hits.keys - setOf("/", "/beat", "/favicon.ico"))
            assertTrue(opened.isEmpty(), "$opened")
            println("ok: scripts cannot leave")

            if (input) {
                screen.click(100, 80 + 30)
                waitFor("a clicked link opens in the browser") { opened.any { it.endsWith("/elsewhere") } }
                screen.click(100, 80 + 110)
                waitFor("a new window opens in the browser") { opened.any { it.endsWith("/window") } }
                assertTrue(alive())
                assertEquals(emptySet(), hits.keys - setOf("/", "/beat", "/favicon.ico"))

                // again if another window took the focus meanwhile
                fun typeAt(x: Int, y: Int, text: String, arrived: () -> Boolean) = (1..5).any {
                    screen.click(x, y)
                    Thread.sleep(300)
                    screen.type(text)
                    Thread.sleep(700)
                    arrived()
                }
                assertTrue(typeAt(100, 80 + 180, "ab") { "ab" in beat()["text"]!! }, "the page does not get the keyboard: ${beat()}")
                println("ok: the page takes the keyboard")
                val inPage = beat()["text"]
                assertTrue(typeAt(300, 35, "cd") { "cd" in typed }, "the app does not get the keyboard back: $typed")
                println("ok: the app takes it back")
                assertEquals(inPage, beat()["text"])
            }

            menu = true
            waitFor("a menu over the page hides it") { hiddenOrSilent() }
            shot("2-menu")
            menu = false
            waitFor("and it comes back") { beat()["hidden"] == "false" && alive() }
            dialog = true
            waitFor("a dialog hides it") { hiddenOrSilent() }
            shot("3-dialog")
            dialog = false
            waitFor("and it comes back") { beat()["hidden"] == "false" && alive() }
            covered = true
            waitFor("the app's drawer hides it") { hiddenOrSilent() }
            covered = false
            waitFor("and it comes back") { beat()["hidden"] == "false" && alive() }

            cardHeight = 200
            waitFor("it follows the card's size") { abs(beat()["h"]!!.toDouble() - 200) <= 1 }
            cardHeight = 320
            waitFor("and back") { abs(beat()["h"]!!.toDouble() - 320) <= 1 }
            SwingUtilities.invokeAndWait { window.size = Dimension(600, 640) }
            waitFor("it follows the window's size") { abs(beat()["w"]!!.toDouble() - screen.contentWidth) <= 2 }

            SwingUtilities.invokeAndWait { runBlocking { list.scrollToItem(0, screen.pixels(100)) } }
            Thread.sleep(700)
            shot("4-scrolled")
            assertEquals(320.0, beat()["h"]!!.toDouble(), 1.0, "scrolling cuts the page, it does not squeeze it")
            if (input) {
                opened.clear()
                // 100 further down in the page than before
                screen.click(100, 80 + 10)
                waitFor("a scrolled page is clicked where it shows") { opened.any { it.endsWith("/window") } }
            }

            page = false
            waitFor("a page that leaves the screen stops") { !alive() }
            page = true
            // The list keeps the line at its top, with the page above it, until the page has its height.
            waitFor("the list shows the page's place") {
                SwingUtilities.invokeAndWait { runBlocking { list.scrollToItem(0) } }
                list.layoutInfo.visibleItemsInfo.any { it.index == 0 && it.size > 0 }
            }
            waitFor("and loads again when it comes back") { alive() }
        } finally {
            SwingUtilities.invokeAndWait { window.dispose() }
            waitFor("closing the window ends the page") { !alive() }
            server.stop(0)
            stopKoin()
        }
    }

    /** A page in a hidden view says so, or stops. */
    private fun hiddenOrSilent(): Boolean = beat()["hidden"] == "true" || System.nanoTime() - beats.last().first > 700_000_000L
}

/** Clicks and types on [window]: through the system on Windows and Linux; as events of its own on macOS, which asks for a permission otherwise. */
internal class Screen(private val window: ComposeWindow) {
    private val mac = System.getProperty("os.name").startsWith("Mac")
    private val robot = if (mac) null else Robot().apply { autoDelay = 40 }
    private val scale get() = window.graphicsConfiguration.defaultTransform.scaleX
    val contentWidth: Int get() = window.contentPane.width

    fun pixels(points: Int): Int = (points * scale).toInt()

    /** Null on macOS when the terminal may not record the screen. */
    fun picture(): BufferedImage? {
        if (robot != null) return robot.createScreenCapture(window.bounds)
        val file = File.createTempFile("window", ".png")
        return try {
            ProcessBuilder("screencapture", "-x", "-o", "-l", number().toString(), file.path).start().waitFor()
            runCatching { ImageIO.read(file) }.getOrNull()
        } finally {
            file.delete()
        }
    }

    /** Makes the app the active one: a window behind others takes its first click as "come forward". */
    private fun activate() {
        val app = send("NSApplication".cls, "sharedApplication")!!
        for (attempt in 1..10) {
            if (send(app, "isActive") != null && send(Pointer(window.windowHandle), "isKeyWindow") != null) return
            send(app, "activateIgnoringOtherApps:", 1)
            SwingUtilities.invokeAndWait { window.toFront() }
            Thread.sleep(300)
        }
        println("the window does not come to the front")
    }

    fun click(x: Int, y: Int) {
        if (robot != null) {
            val at = window.contentPane.locationOnScreen
            robot.mouseMove(at.x + x, at.y + y)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            return
        }
        activate()
        val at = Point.ByValue().also { it.x = x.toDouble(); it.y = (window.contentPane.height - y).toDouble() }
        for ((type, pressure) in listOf(1L to 1f, 2L to 0f)) {
            post("mouseEventWithType:location:modifierFlags:timestamp:windowNumber:context:eventNumber:clickCount:pressure:",
                type, at, 0L, System.nanoTime() / 1e9, number(), null, 0L, 1L, pressure)
            Thread.sleep(40)
        }
    }

    fun type(text: String) {
        for (c in text) {
            if (robot != null) {
                robot.keyPress(KeyEvent.getExtendedKeyCodeForChar(c.code))
                robot.keyRelease(KeyEvent.getExtendedKeyCodeForChar(c.code))
                continue
            }
            val key = mapOf('a' to 0, 'b' to 11, 'c' to 8, 'd' to 2).getValue(c).toShort()
            val s = send("NSString".cls, "stringWithUTF8String:", c.toString())
            for (type in listOf(10L, 11L)) {
                post("keyEventWithType:location:modifierFlags:timestamp:windowNumber:context:characters:charactersIgnoringModifiers:isARepeat:keyCode:",
                    type, Point.ByValue(), 0L, System.nanoTime() / 1e9, number(), null, s, s, 0, key)
                Thread.sleep(40)
            }
        }
    }

    private fun number(): Long = Pointer.nativeValue(send(Pointer(window.windowHandle), "windowNumber"))

    private fun post(selector: String, vararg args: Any?) {
        val event = send("NSEvent".cls, selector, *args)
        send(send("NSApplication".cls, "sharedApplication")!!, "postEvent:atStart:", event, 0)
    }

    private val objc by lazy { NativeLibrary.getInstance("objc") }
    private val String.cls: Pointer get() = objc.getFunction("objc_getClass").invokePointer(arrayOf(this))
    private fun send(to: Pointer, selector: String, vararg args: Any?): Pointer? {
        val f: Function = objc.getFunction("objc_msgSend")
        return f.invokePointer(arrayOf(to, objc.getFunction("sel_registerName").invokePointer(arrayOf(selector)), *args))
    }

    @Structure.FieldOrder("x", "y")
    open class Point : Structure() {
        @JvmField var x = 0.0
        @JvmField var y = 0.0

        class ByValue : Point(), Structure.ByValue
    }
}
