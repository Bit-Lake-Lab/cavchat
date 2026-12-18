package com.bitlakelab.cavchat.account

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * [FakeCloud] over real HTTP on 127.0.0.1: the API's link and session endpoints and Firebase's
 * three, on one port, plus a bare approval page at `/link?code=…` that approves as the fake's
 * user, and `/_mock/requests` lists what the apps sent. For the end-to-end test and for trying
 * an app build against it:
 *
 *     ./gradlew :composeApp:mockCloudServer --args=8790
 *     # desktop:  ./gradlew :composeApp:run --args="--cavchat-account-api=http://127.0.0.1:8790 \
 *     #             --cavchat-account-web=http://127.0.0.1:8790 --cavchat-account-firebase=http://127.0.0.1:8790"
 *     # Android emulator (debug build): adb reverse tcp:8790 tcp:8790, then the same values as extras
 */
class MockCloudServer(port: Int = 0, clock: () -> Long = System::currentTimeMillis) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
    val url: String = "http://127.0.0.1:${server.address.port}"
    private val fake = FakeCloud(clock, webBase = url)

    init {
        server.createContext("/") { ex -> ex.use { serve(it) } }
        server.executor = Executors.newCachedThreadPool { r -> Thread(r, "mock-cloud").apply { isDaemon = true } }
        server.start()
    }

    /** Reads or changes the fake while no request is being served. */
    fun <T> fake(block: (FakeCloud) -> T): T = synchronized(fake) { block(fake) }

    override fun close() = server.stop(0)

    private fun serve(ex: HttpExchange) {
        val path = ex.requestURI.rawPath
        val query = ex.requestURI.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }
            .associate { URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8) }
        val body = ex.requestBody.readBytes().decodeToString()
        if (ex.requestMethod == "GET" && path == "/link") return page(ex, query["code"].orEmpty(), approved = null)
        if (ex.requestMethod == "GET" && path == "/_mock/requests") return json(ex, requestLog())
        if (ex.requestMethod == "POST" && path == "/link") {
            val form = body.split('&').associate { URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8) }
            val code = form["code"].orEmpty()
            val ok = runCatching { fake { if (form["action"] == "deny") it.deny(code) else it.approve(code) } }.isSuccess
            return page(ex, code, approved = ok && form["action"] != "deny", failed = !ok)
        }
        val headers = ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
        val res = fake { it.handle(FakeCloud.Request(ex.requestMethod, path, query, headers, body)) }
        val bytes = res.body.encodeToByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(res.status, if (res.status == 204 || bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty() && res.status != 204) ex.responseBody.write(bytes)
    }

    /** What the apps sent so far (method, path, headers; bodies of the API calls), for checking by hand. */
    private fun requestLog(): String = fake { f ->
        kotlinx.serialization.json.buildJsonArray {
            f.requests.forEach { r ->
                add(kotlinx.serialization.json.buildJsonObject {
                    put("method", kotlinx.serialization.json.JsonPrimitive(r.method))
                    put("path", kotlinx.serialization.json.JsonPrimitive(r.path))
                    put("headers", kotlinx.serialization.json.JsonObject(r.headers.filterKeys { it.startsWith("x-") }.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }))
                    if (r.path.startsWith("/v1/link/") || r.path.startsWith("/v1/sessions/")) put("body", kotlinx.serialization.json.JsonPrimitive(r.body))
                })
            }
        }.toString()
    }

    private fun json(ex: HttpExchange, text: String) {
        val bytes = text.encodeToByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.write(bytes)
    }

    private fun page(ex: HttpExchange, code: String, approved: Boolean?, failed: Boolean = false) {
        val esc = code.filter { it.isLetterOrDigit() || it == '-' }
        val html = buildString {
            append("<!doctype html><meta name=viewport content='width=device-width'><title>Mock CavChat</title>")
            append("<body style='font-family:sans-serif;padding:24px'><h1>Mock CavChat sign-in</h1>")
            when {
                failed -> append("<p>That code is not pending.</p>")
                approved == true -> append("<p id=done>Approved $esc. You can go back to the app.</p>")
                approved == false -> append("<p id=done>Declined $esc.</p>")
                else -> append(
                    "<p>Sign in the device with code <b>$esc</b>?</p><form method=post action=/link>" +
                        "<input type=hidden name=code value='$esc'>" +
                        "<button name=action value=approve style='font-size:20px'>Approve</button> " +
                        "<button name=action value=deny style='font-size:20px'>Deny</button></form>",
                )
            }
            append("</body>")
        }.encodeToByteArray()
        ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        ex.sendResponseHeaders(200, html.size.toLong())
        ex.responseBody.write(html)
    }
}

/** `./gradlew :composeApp:mockCloudServer --args=PORT` (default 8790); runs until stopped. */
fun main(args: Array<String>) {
    val server = MockCloudServer(args.firstOrNull()?.toIntOrNull() ?: 8790)
    println("Mock CavChat Cloud at ${server.url} (approve at ${server.url}/link?code=…)")
    Thread.currentThread().join()
}
