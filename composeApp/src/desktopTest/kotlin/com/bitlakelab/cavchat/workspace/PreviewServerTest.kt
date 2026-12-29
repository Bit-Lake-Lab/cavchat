package com.bitlakelab.cavchat.workspace

import com.bitlakelab.cavchat.TestPlatform
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.workspace.ChatFiles
import kotlinx.coroutines.runBlocking
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The chat's page server over real sockets. */
class PreviewServerTest {
    private val files = ChatFiles(ConversationStore(TestPlatform())).apply { show("llm_chat", "c1") }
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    @AfterTest
    fun tearDown() = files.stopServer()

    private fun get(url: String, vararg headers: String): HttpResponse<String> =
        http.send(HttpRequest.newBuilder(URI(url)).apply { if (headers.isNotEmpty()) headers(*headers) }.build(), HttpResponse.BodyHandlers.ofString())

    private fun write(text: String) = files.written("c1", text) { error(it) }

    @Test
    fun aPageIsServedWithItsFilesAndNoInternet() = runBlocking {
        write("```html index.html\n<!DOCTYPE html><html><head><title>T</title></head><body>hola ñ</body></html>\n```\n```css css/a.css\nb{}\n```")
        val url = files.preview("index.html")
        assertTrue(url.startsWith("http://127.0.0.1:"))
        val r = get(url)
        assertEquals(200, r.statusCode())
        assertTrue("hola ñ" in r.body() && r.body().startsWith("<!DOCTYPE html><html><head><meta name=\"viewport\""))
        val policy = r.headers().firstValue("content-security-policy").get()
        assertTrue(policy.startsWith("default-src 'self'") && "http" !in policy)
        assertEquals("text/css; charset=utf-8", get(url.replace("index.html", "css/a.css")).headers().firstValue("content-type").get())
        assertEquals(404, get(url.replace("index.html", "none.js")).statusCode())
        files.allowInternet(true)
        assertTrue(get(url).headers().firstValue("content-security-policy").get().startsWith("default-src *"))
    }

    /** Phones stop it whenever the app goes away: an error nobody catches there closes the app. */
    @Test
    fun stoppingItThrowsNowhere() = runBlocking {
        write("```txt a.txt\na\n```")
        val uncaught = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, t -> uncaught += t }
        try {
            repeat(40) {
                assertEquals(200, get(files.preview("a.txt")).statusCode())
                files.stopServer()
            }
            kotlinx.coroutines.delay(300)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertEquals(emptyList(), uncaught.toList())
    }

    @Test
    fun nothingIsServedWithoutTheSecretOrToAnotherHost() = runBlocking {
        write("```txt a.txt\nsecret\n```")
        val url = files.preview("a.txt")
        val origin = files.previewOrigin!!
        assertEquals(404, get(origin + "a.txt").statusCode())
        assertEquals(404, get(origin).statusCode())
        // a page asking for "/a.txt" gets the file at the top of the folder
        val r = get(origin + "a.txt", "Referer", url)
        assertEquals(307, r.statusCode())
        assertEquals(URI(url).path, r.headers().firstValue("location").get())
        val port = URI(origin).port
        val raw = Socket("127.0.0.1", port).use { s ->
            s.getOutputStream().write("GET ${URI(url).path} HTTP/1.1\r\nHost: evil.example:$port\r\n\r\n".toByteArray())
            s.getInputStream().readAllBytes().decodeToString()
        }
        assertTrue(raw.startsWith("HTTP/1.1 403"), raw)
        assertFalse("secret" in raw)
        val up = Socket("127.0.0.1", port).use { s ->
            s.getOutputStream().write("GET ${URI(url).path.substringBeforeLast('/')}/../index.json HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n".toByteArray())
            s.getInputStream().readAllBytes().decodeToString()
        }
        assertTrue(up.startsWith("HTTP/1.1 404"), up)
    }

    @Test
    fun thePageFollowsWhatTheModelWritesAndReportsItsErrors() = runBlocking {
        files.writing("c1", "```html index.html\n<h1>One</h1><script>let a")
        val url = files.preview("index.html")
        val base = url.substringBeforeLast('/') + "/__cavchat"
        val first = get("$base/revision").body()
        assertTrue("<h1>One</h1>" in get(url).body() && "let a" !in get(url).body())
        write("```html index.html\n<h1>Two</h1><script>let a = 1</script>\n```")
        assertNotEquals(first, get("$base/revision").body())
        assertTrue("let a = 1" in get(url).body())
        http.send(HttpRequest.newBuilder(URI("$base/report")).POST(HttpRequest.BodyPublishers.ofString("x is not defined")).build(), HttpResponse.BodyHandlers.discarding())
        assertEquals(listOf("x is not defined"), files.problems.value)
        // another conversation: this server is gone
        files.show("llm_chat", "c2")
        assertFailsWith<java.io.IOException> { (URI(url).toURL().openConnection() as HttpURLConnection).apply { connectTimeout = 2000 }.responseCode }
        assertTrue(files.files.value.isEmpty())
    }
}
