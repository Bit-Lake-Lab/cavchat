package com.bitlakelab.cavchat.feature.workspace

import dev.whyoleg.cryptography.random.CryptographyRandom
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readFully
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/** What the preview asks for: files by path, the count that goes up when they change, and the user's leave to use the internet. */
interface PreviewSite {
    fun read(path: String): ByteArray?
    val revision: Long
    val internet: Boolean
    /** A problem the page met: a script's error, or something it wanted from the internet. */
    fun report(message: String)
}

/**
 * A web server for one conversation's pages, on this device only: 127.0.0.1, a port of its own (so
 * a page's storage is not another chat's) and a secret first folder nothing else can guess. A page
 * gets no internet unless the user allows it (the Content-Security-Policy), and loads again by
 * itself when its files change.
 */
class PreviewServer private constructor(
    private val site: PreviewSite,
    private val scope: CoroutineScope,
    private val selector: SelectorManager,
    private val socket: ServerSocket,
) {
    private val secret = buildString { repeat(24) { append(ALPHABET[CryptographyRandom.nextInt(ALPHABET.length)]) } }
    private val port = (socket.localAddress as InetSocketAddress).port
    private val host = "127.0.0.1:$port"
    /** Every page of this server starts with it. */
    val origin = "http://$host/"

    fun url(path: String): String = origin + secret + "/" + path.split('/').joinToString("/") { com.bitlakelab.cavchat.platform.PlatformActions.encode(it) }

    private fun start() {
        scope.launch {
            while (isActive) {
                // [stop] closes the socket under an accept that is waiting, and that throws on some platforms
                val s = runCatching { socket.accept() }.getOrNull()
                if (s == null) { ensureActive(); delay(200); continue }
                launch { runCatching { withTimeoutOrNull(TIMEOUT_MS) { serve(s) } }; runCatching { s.close() } }
            }
        }
    }

    fun stop() {
        scope.cancel()
        runCatching { socket.close() }
        runCatching { selector.close() }
    }

    private suspend fun serve(s: Socket) {
        val input = s.openReadChannel()
        val out = s.openWriteChannel(autoFlush = false)
        val request = input.readUTF8Line(MAX_LINE)?.split(' ') ?: return
        val headers = HashMap<String, String>()
        while (headers.size < 100) {
            val l = input.readUTF8Line(MAX_LINE) ?: break
            if (l.isEmpty()) break
            headers[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':', "").trim()
        }
        val r = answer(request.getOrElse(0) { "" }, request.getOrElse(1) { "" }, headers, input)
        val head = buildString {
            append("HTTP/1.1 ").append(r.status).append("\r\n")
            append("Content-Length: ").append(r.body.size).append("\r\nConnection: close\r\nCache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\nReferrer-Policy: same-origin\r\nCross-Origin-Resource-Policy: same-origin\r\n")
            r.headers.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
            append("\r\n")
        }
        out.writeFully(head.encodeToByteArray())
        if (request[0] != "HEAD") out.writeFully(r.body)
        out.flushAndClose()
    }

    private class Reply(val status: String, val body: ByteArray, val headers: Map<String, String> = emptyMap())

    private fun notFound() = Reply("404 Not Found", "Not found".encodeToByteArray(), mapOf("Content-Type" to "text/plain"))

    private suspend fun answer(method: String, target: String, headers: Map<String, String>, input: ByteReadChannel): Reply {
        // another name for this address is another site's page reaching for it (DNS rebinding)
        if (headers["host"] != host) return Reply("403 Forbidden", ByteArray(0))
        val path = decode(target.substringBefore('?').substringBefore('#')) ?: return notFound()
        if (!path.startsWith("/$secret/")) {
            // "/style.css" in a page: the file at the top of its folder
            val from = headers["referer"].orEmpty()
            if (!from.startsWith("$origin$secret/")) return notFound()
            return Reply("307 Temporary Redirect", ByteArray(0), mapOf("Location" to "/$secret$target"))
        }
        val file = path.removePrefix("/$secret/")
        if (file == "$INTERNAL/revision") return Reply("200 OK", site.revision.toString().encodeToByteArray(), mapOf("Content-Type" to "text/plain"))
        if (file == "$INTERNAL/report" && method == "POST") {
            val n = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_REPORT) ?: 0
            val b = ByteArray(n)
            input.readFully(b, 0, n)
            site.report(b.decodeToString().take(MAX_REPORT))
            return Reply("204 No Content", ByteArray(0))
        }
        if (method != "GET" && method != "HEAD") return Reply("405 Method Not Allowed", ByteArray(0))
        val name = if (file.isEmpty() || file.endsWith("/")) file + "index.html" else file
        val bytes = site.read(name) ?: return notFound()
        val mime = FileKind.mime(name)
        val text = mime.startsWith("text/") || mime.endsWith("json") || mime.endsWith("xml")
        val body = if (mime == "text/html") page(bytes.decodeToString()).encodeToByteArray() else bytes
        return Reply("200 OK", body, mapOf("Content-Type" to if (text) "$mime; charset=utf-8" else mime, "Content-Security-Policy" to policy()))
    }

    private fun policy() = if (site.internet) {
        "default-src * data: blob: 'unsafe-inline' 'unsafe-eval'; frame-ancestors 'none'"
    } else {
        "default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; form-action 'self'; base-uri 'self'; frame-ancestors 'none'"
    }

    /** [html] with the app's script first: it reports errors and loads the page again when its files change. */
    private fun page(html: String): String {
        val script = "<script>" + SCRIPT.replace("REVISION", site.revision.toString()).replace("BASE", "/$secret/$INTERNAL") + "</script>"
        val at = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html) ?: Regex("<html[^>]*>", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("^\\s*<!doctype[^>]*>", RegexOption.IGNORE_CASE).find(html)
        val i = at?.let { it.range.last + 1 } ?: 0
        // a page that does not say it shows tiny on a phone
        val viewport = if (html.contains("viewport", ignoreCase = true)) "" else "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
        return html.substring(0, i) + viewport + script + html.substring(i)
    }

    companion object {
        private const val ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"
        private const val INTERNAL = "__cavchat"
        private const val MAX_LINE = 16_384
        private const val MAX_REPORT = 2_000
        private const val TIMEOUT_MS = 15_000L

        suspend fun start(site: PreviewSite): PreviewServer {
            val selector = SelectorManager(Dispatchers.IO)
            val socket = try { aSocket(selector).tcp().bind("127.0.0.1", 0) } catch (t: Throwable) { selector.close(); throw t }
            return PreviewServer(site, CoroutineScope(SupervisorJob() + Dispatchers.IO), selector, socket).also { it.start() }
        }

        /** %-escapes undone, or null when they are not UTF-8 or hide a way out of the folder. */
        internal fun decode(s: String): String? {
            val out = ByteSink()
            var i = 0
            while (i < s.length) {
                if (s[i] == '%') {
                    val v = s.substring(i + 1, minOf(i + 3, s.length)).takeIf { it.length == 2 }?.toIntOrNull(16) ?: return null
                    out.bytes(byteArrayOf(v.toByte()))
                    i += 3
                } else { out.ascii(s[i].toString()); i++ }
            }
            val t = out.toByteArray().decodeToString()
            return t.takeUnless { p -> p.split('/', '\\').any { it == ".." } || '\u0000' in p }
        }

        /**
         * The revision is asked for a few times a second only while the page is in sight, and no
         * more once the server is gone.
         */
        private const val SCRIPT = """(function(){
var sent=0,failed=0,rev="REVISION";
function report(m){if(sent++<20)fetch("BASE/report",{method:"POST",body:String(m).slice(0,1500)}).catch(function(){})}
addEventListener("error",function(e){if(e.message)report(e.message+(e.lineno?" (line "+e.lineno+")":""))});
addEventListener("unhandledrejection",function(e){report(e.reason&&e.reason.message||e.reason)});
addEventListener("securitypolicyviolation",function(e){if(/^(http|ws)/.test(e.blockedURI))report("internet: "+e.blockedURI)});
var ce=console.error;console.error=function(){report([].slice.call(arguments).join(" "));ce.apply(console,arguments)};
var key="cavchat-scroll"+location.pathname;
addEventListener("load",function(){try{var y=sessionStorage.getItem(key);if(y){sessionStorage.removeItem(key);scrollTo(0,+y)}}catch(e){}});
setInterval(function(){if(document.hidden||failed>5)return;fetch("BASE/revision").then(function(r){return r.text()}).then(function(t){failed=0;
if(t!==rev){rev=t;try{sessionStorage.setItem(key,scrollY)}catch(e){}location.reload()}}).catch(function(){failed++})},600);
})();"""
    }
}
