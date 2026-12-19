package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.RelayMessages
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.relayHttpClient
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import kotlin.system.exitProcess

/**
 * A fake CavCode host on the real relay, for trying the app's CavCode screens end to end before
 * CavCode itself is there. It makes a throwaway account user (a Firebase custom token from the
 * service account), signs a "CavCode" in with the device-link flow, registers as a host and
 * serves [FakeCavCodeHost] to every app that connects. The user is deleted on `/quit` or Ctrl-C.
 *
 *     CAVCHAT_SA_B64=… CAVCHAT_API_KEY=… ./gradlew :composeApp:fakeCavCodeHost [--args=PORT]
 *
 * Control, on 127.0.0.1:PORT (8791 by default):
 * - `GET /status`: the host id and key fingerprint;
 * - `POST /token?file=PATH`: writes a fresh custom token for the throwaway user to PATH (mode 600),
 *   for the app's `account-test-token` launch option, so the app signs in to the same account;
 * - `POST /leave`, `POST /return`: turns remote off (apps get 4404) and on again;
 * - `POST /quit`: deletes the user and stops.
 */
fun main(args: Array<String>) = runBlocking {
    val port = args.firstOrNull()?.toIntOrNull() ?: 8791
    val step = System.getenv("FAKE_HOST_STEP")?.toLongOrNull() ?: 90L
    val live = LiveFakeHost(
        api = System.getenv("CAVCHAT_API") ?: "https://cavchat-api.bitlakelab.com",
        serviceAccount = Json.parseToJsonElement(String(Base64.getDecoder().decode(env("CAVCHAT_SA_B64")))).jsonObject,
        apiKey = env("CAVCHAT_API_KEY"),
        step = step,
    )
    Runtime.getRuntime().addShutdownHook(Thread { runBlocking { live.cleanup() } })
    live.start()
    live.serveControl(port)
    println("fake host: control on http://127.0.0.1:$port (status, token?file=, leave, return, quit)")
    while (true) delay(60_000)
}

private fun env(name: String): String = System.getenv(name)?.takeIf { it.isNotBlank() } ?: error("$name is not set")

class LiveFakeHost(private val api: String, private val serviceAccount: JsonObject, private val apiKey: String, step: Long) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = relayHttpClient()
    private val json = Json { ignoreUnknownKeys = true }
    private val uid = "e2e-cavcode-app-${System.currentTimeMillis()}"
    private val host = FakeCavCodeHost(scope, step)
    private var webSession = ""
    private var cliToken = ""
    private var cliSession = ""
    private var socket: DefaultClientWebSocketSession? = null
    private var hostId = ""
    private var fingerprint = ""
    private val keys = runBlocking { RemoteCrypto.generateKeyPair() }
    private var cleaned = false

    private class Ch(val encrypted: FakeCavCodeHost.Encrypted, val inbox: Channel<String>)

    private val channels = java.util.concurrent.ConcurrentHashMap<String, Ch>()

    suspend fun start() {
        val web = signIn(customToken(uid))
        val s = call("POST", "/v1/sessions", web, null, "web", buildJsonObject {
            put("client", "web")
            putJsonObject("device") { put("installation_id", "web-$uid"); put("platform", "web"); put("name", "Fake host's browser") }
        })
        webSession = s.obj("session").str("id")
        val link = call("POST", "/v1/link/start", null, null, "cli", buildJsonObject {
            put("client", "cli"); put("product", "cavcode")
            putJsonObject("device") { put("installation_id", "cavcode-$uid"); put("platform", "macos"); put("name", "Fake MacBook"); put("app_version", "0.1.0") }
        })
        approve(link.str("user_code"))
        var poll: JsonObject
        do {
            delay(3_100)
            poll = call("POST", "/v1/link/poll", null, null, "cli", buildJsonObject { put("link_id", link.str("link_id")); put("poll_secret", link.str("poll_secret")) })
        } while (poll.str("status") != "approved")
        cliSession = poll.obj("session").str("id")
        cliToken = signIn(poll.str("custom_token"))
        fingerprint = RemoteCrypto.fingerprint(keys.publicKey)
        register()
        println("fake host: user $uid, host $hostId, fingerprint $fingerprint")
    }

    /** Opens the host socket and registers; serves channels until it ends. */
    private suspend fun register() {
        val ws = http.webSocketSession(api.replaceFirst("http", "ws") + "/v1/remote/host") {
            header("Authorization", "Bearer $cliToken")
            header("X-CavChat-Session", cliSession)
            header("X-CavChat-Client", "cli")
            header("X-CavChat-Version", "0.1.0")
        }
        socket = ws
        ws.send(Frame.Text(buildJsonObject {
            put("type", "register"); put("name", "Fake MacBook"); put("project", "cavchat"); put("app_version", "0.1.0")
            put("public_key", B64Url.encode(keys.publicKey)); put("protocol", RemoteCrypto.PROTOCOL)
        }.toString()))
        val first = RelayMessages.parse((ws.incoming.receive() as Frame.Text).readText())
        check(RelayMessages.type(first) == "registered") { "not registered: $first" }
        hostId = RelayMessages.string(first, "host_id")!!
        scope.launch {
            for (frame in ws.incoming) {
                if (frame !is Frame.Text) continue
                val m = RelayMessages.parse(frame.readText())
                val channel = RelayMessages.string(m, "channel")
                when (RelayMessages.type(m)) {
                    "ping" -> ws.send(Frame.Text(RelayMessages.PONG))
                    "open" -> {
                        val device = m["device"] as? JsonObject
                        println("fake host: ${device?.get("platform")} ${device?.get("name")} opened $channel")
                        val enc = FakeCavCodeHost.Encrypted.open(host, keys, RelayMessages.string(m, "public_key")!!) { payload ->
                            ws.send(Frame.Text(buildJsonObject { put("type", "data"); put("channel", channel); put("payload", payload) }.toString()))
                        }
                        val ch = Ch(enc, Channel(Channel.UNLIMITED))
                        channels[channel!!] = ch
                        // in order, one at a time: the frame counters must follow the frames
                        scope.launch {
                            for (payload in ch.inbox) {
                                try {
                                    enc.receive(payload)
                                } catch (e: Exception) {
                                    println("fake host: frame did not open on $channel, closing it (${e.message})")
                                    ws.send(Frame.Text(buildJsonObject { put("type", "close"); put("channel", channel) }.toString()))
                                    break
                                }
                            }
                        }
                    }
                    "data" -> channels[channel]?.inbox?.send(RelayMessages.string(m, "payload")!!)
                    "close" -> channels.remove(channel)?.let { it.inbox.close(); it.encrypted.channel.closed(); println("fake host: $channel closed") }
                }
            }
            println("fake host: host socket ended (${ws.closeReason.await()})")
        }
    }

    suspend fun approve(code: String): JsonObject {
        val web = signIn(customToken(uid))
        call("GET", "/v1/link/$code", web, webSession, "web", null)
        return call("POST", "/v1/link/$code/approve", web, webSession, "web", null)
    }

    suspend fun leave() {
        socket?.close()
        socket = null
        channels.values.forEach { it.inbox.close() }
        channels.clear()
    }

    suspend fun comeBack() {
        cliToken = signIn(customToken(uid)) // a fresh token for the same user and CavCode session
        register()
    }

    suspend fun cleanup() {
        if (cleaned) return
        cleaned = true
        runCatching { leave() }
        runCatching {
            val fresh = signIn(customToken(uid))
            call("DELETE", "/v1/me", fresh, null, "web", null)
            println("fake host: deleted $uid")
        }.onFailure { println("fake host: could not delete $uid: ${it.message}") }
    }

    fun serveControl(port: Int) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
        fun handle(path: String, block: suspend (Map<String, String>) -> String) = server.createContext(path) { ex ->
            val query = ex.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val (status, body) = try {
                200 to runBlocking { block(query) }
            } catch (e: Exception) {
                500 to (e.message ?: "error")
            }
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        handle("/status") { buildJsonObject { put("host_id", hostId); put("fingerprint", fingerprint); put("channels", channels.size); put("requests", host.requests.size) }.toString() }
        handle("/token") { q ->
            val file = java.io.File(q.getValue("file"))
            file.writeText(customToken(uid))
            java.nio.file.Files.setPosixFilePermissions(file.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))
            "written"
        }
        handle("/leave") { leave(); "left" }
        handle("/return") { comeBack(); "back as $hostId" }
        handle("/quit") {
            scope.launch {
                delay(200)
                cleanup()
                exitProcess(0)
            }
            "quitting"
        }
        server.start()
    }

    // -----------------------------------------------------------------------------------------

    private fun customToken(uid: String): String {
        fun b64(o: JsonElement) = Base64.getUrlEncoder().withoutPadding().encodeToString(o.toString().toByteArray())
        val now = System.currentTimeMillis() / 1000
        val unsigned = b64(buildJsonObject { put("alg", "RS256"); put("typ", "JWT") }) + "." + b64(buildJsonObject {
            put("iss", serviceAccount.str("client_email")); put("sub", serviceAccount.str("client_email"))
            put("aud", "https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit")
            put("iat", now); put("exp", now + 3600); put("uid", uid)
        })
        val pem = serviceAccount.str("private_key").lines().filter { !it.startsWith("-----") }.joinToString("")
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)))
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(key); update(unsigned.toByteArray()) }.sign()
        return unsigned + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sig)
    }

    private suspend fun signIn(customToken: String): String {
        val r = http.request("https://identitytoolkit.googleapis.com/v1/accounts:signInWithCustomToken?key=$apiKey") {
            method = HttpMethod.Post
            setBody(TextContent(buildJsonObject { put("token", customToken); put("returnSecureToken", true) }.toString(), ContentType.Application.Json))
        }
        val o = json.parseToJsonElement(r.bodyAsText()).jsonObject
        return (o["idToken"] as? JsonPrimitive)?.content ?: error("sign-in failed: ${(o["error"] as? JsonObject)?.get("message")}")
    }

    private suspend fun call(method: String, path: String, token: String?, session: String?, client: String, body: JsonObject?): JsonObject {
        val r = http.request(api + path) {
            this.method = HttpMethod.parse(method)
            header("X-CavChat-Client", client)
            header("X-CavChat-Version", "e2e")
            token?.let { header("Authorization", "Bearer $it") }
            session?.let { header("X-CavChat-Session", it) }
            body?.let { setBody(TextContent(it.toString(), ContentType.Application.Json)) }
        }
        val text = r.bodyAsText()
        check(r.status.value in 200..299) { "$method $path: ${r.status.value} ${text.take(200)}" }
        return if (text.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(text).jsonObject
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content ?: error("no $k")
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject ?: error("no $k")
}
