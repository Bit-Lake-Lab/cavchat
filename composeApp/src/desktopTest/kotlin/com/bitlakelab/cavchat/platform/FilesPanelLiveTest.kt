package com.bitlakelab.cavchat.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.bitlakelab.cavchat.TestApp
import com.bitlakelab.cavchat.TestPlatform
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.workspace.ChatFiles
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavchat.ui.chat.WithFilesPanel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.awt.Dimension
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chat's page in the files panel on the system's web engine: while it is written, under the
 * panel's menu, closed, and in another chat. Like [WebPageLiveTest], only with CAVCHAT_WEBVIEW_TEST=1.
 */
@OptIn(ExperimentalComposeUiApi::class, ComposeToolingApi::class)
class FilesPanelLiveTest {
    private class Beat(val at: Long, val page: String, val from: String, val width: Double, val height: Double)

    private val beats = CopyOnWriteArrayList<Beat>()

    // the pages may use the internet here, which lets them reach the test
    private fun serve(): HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        createContext("/") { x ->
            val q = x.requestURI.query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            if (q["hidden"] == "false") beats += Beat(System.nanoTime(), q["page"]!!, q["from"]!!, q["w"]!!.toDouble(), q["h"]!!.toDouble())
            x.sendResponseHeaders(204, -1)
            x.close()
        }
        start()
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!check()) {
            assertTrue(System.nanoTime() < end, "$what: not in 20 s; last beat ${beats.lastOrNull()?.run { "$page $from $width x $height" }}")
            Thread.sleep(50)
        }
        println("ok: $what")
    }

    /** The pages that show, from now on. */
    private fun showing(): Set<String> {
        Thread.sleep(400)
        val since = System.nanoTime()
        Thread.sleep(600)
        return beats.filter { it.at > since }.map { it.page }.toSet()
    }

    private fun ComposeWindow.find(tag: String): SemanticsNode? {
        fun SemanticsNode.find(): SemanticsNode? = if (config.getOrNull(SemanticsProperties.TestTag) == tag) this else children.firstNotNullOfOrNull { it.find() }
        return semanticsOwners.toList().asReversed().firstNotNullOfOrNull { it.unmergedRootSemanticsNode.find() }
    }

    private fun <T> onSwing(action: () -> T): T {
        var r: Result<T>? = null
        SwingUtilities.invokeAndWait { r = runCatching(action) }
        return r!!.getOrThrow()
    }

    private fun ComposeWindow.press(tag: String) {
        waitFor("$tag is there") { onSwing { find(tag) != null } }
        onSwing { find(tag)!!.config[SemanticsActions.OnClick].action!!() }
    }

    @Test
    fun aChatsPageInThePanel() {
        assumeTrue(System.getenv("CAVCHAT_WEBVIEW_TEST") == "1")
        val server = serve()
        val shots = System.getenv("CAVCHAT_WEBVIEW_SHOTS")?.let(::File)?.apply { mkdirs() }
        fun page(name: String) = """<!DOCTYPE html><html><body style="background:#0a7d4f;color:white"><h1>$name</h1><script>
            setInterval(() => { new Image().src = 'http://127.0.0.1:${server.address.port}/?' + new URLSearchParams({page: '$name', from: location.port, w: innerWidth, h: innerHeight, hidden: document.hidden, t: Date.now()}) }, 100)
            </script><p>The end of $name</p>"""
        startKoin { modules(module { single<Platform> { TestPlatform() }; single<PlatformActions> { object : PlatformActions { override fun openUrl(url: String) = true } } }) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val app = runBlocking { TestApp(scope).start() }
        val store = ConversationStore(app.platform)
        val files = ChatFiles(store)
        val vm = onSwing { ChatViewModel(ChatFeatures.aiChat, "vision", app.engines, app.models, app.catalog, app.settings, store, files = files) }
        fun chat() = vm.conversation.value.id
        val window = onSwing {
            ComposeWindow().apply {
                size = Dimension(1200, 700)
                setLocation(60, 60)
                setContent { MaterialTheme { WithFilesPanel(vm, false) { Box(Modifier.fillMaxSize()) { Text("The chat") } } } }
                isVisible = true
                toFront()
            }
        }
        val screen = Screen(window)
        fun shot(name: String) = screen.picture()?.let { p -> shots?.let { ImageIO.write(p, "png", File(it, "$name.png")) } }
        fun inItsPlace(): Boolean {
            val at = onSwing { window.find("page-preview")?.boundsInWindow } ?: return false
            val panel = onSwing { window.find("files-panel")?.boundsInWindow } ?: return false
            val b = beats.last()
            val scale = screen.pixels(100) / 100f
            return at.top >= panel.top + 52 * scale && abs(b.width - at.width / scale) <= 2 && abs(b.height - at.height / scale) <= 2
        }
        try {
            assertTrue(inlineWebViews, "no web engine here")
            waitFor("the chat has its files") { onSwing { files.writing(chat(), "x"); files.beside } }
            onSwing { files.allowInternet(true) }

            onSwing { files.writing(chat(), "```html index.html\n" + page("one") + "\n<p>and mo") }
            waitFor("a page shows while it is written") { "one" in showing() }
            waitFor("below the panel's bar, as large as its place") { inItsPlace() }
            shot("panel-1-writing")
            onSwing { files.writing(chat(), "```html index.html\n" + page("two") + "\n<p>and more") }
            waitFor("it follows what is written") { showing() == setOf("two") }
            onSwing { assertEquals(1, files.written(chat(), "```html index.html\n" + page("three") + "\n```") { error(it) }.size) }
            waitFor("and the page at its end") { showing() == setOf("three") }

            window.press("file-menu")
            waitFor("the menu is over no page") { showing().isEmpty() }
            shot("panel-2-menu")
            window.press("file-internet")
            waitFor("the internet is blocked again") { showing().isEmpty() && !files.internet.value }
            onSwing { files.allowInternet(true) }
            waitFor("the page is back") { showing() == setOf("three") }

            val port = beats.last().from
            window.press("files-close")
            waitFor("closing the panel ends the page") { showing().isEmpty() }
            // as a phone does while the app is away
            onSwing { files.stopServer(); files.open("index.html") }
            waitFor("the page loads from the new server") { showing() == setOf("three") && beats.last().from != port }

            onSwing { vm.newChat() }
            waitFor("another chat has no page of this one") { showing().isEmpty() && files.panel.value == null }
            onSwing { files.writing(chat(), "x"); files.allowInternet(true); files.writing(chat(), "```html index.html\n" + page("other") + "\n```") }
            waitFor("only its own") { showing() == setOf("other") }
            assertEquals("other", beats.last().page)

            // no room beside the chat: the panel is a dialog, the page in it
            onSwing { files.written(chat(), "```html index.html\n" + page("other") + "\n```") { error(it) }; window.size = Dimension(620, 700) }
            waitFor("a narrow window shows the page over the chat") { showing() == setOf("other") && inItsPlace() }
            shot("panel-3-narrow")
            window.press("file-menu")
            waitFor("its menu is over no page") { showing().isEmpty() }
        } finally {
            onSwing { window.dispose() }
            files.stopServer()
            server.stop(0)
            scope.cancel()
            stopKoin()
        }
        waitFor("closing the window ends the page") { showing().isEmpty() }
    }
}
