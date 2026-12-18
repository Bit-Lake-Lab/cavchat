package com.bitlakelab.cavchat.account

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The CavChat Cloud API's device link and current-session endpoints (cavchat-cloud docs/API.md)
 * and the three Firebase Authentication REST calls the app makes, in memory. The unit tests
 * reach it through Ktor's MockEngine, the JVM end-to-end test and the emulator through a real
 * HTTP server (MockCloudServer).
 */
class FakeCloud(private val now: () -> Long, var webBase: String = "https://cavchat.test") {
    data class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: String)
    data class Response(val status: Int, val body: String = "")

    class Link(
        val id: String, val secret: String, val code: String, val client: String, val device: JsonObject,
        val expiresAt: Long, var status: String = "pending", var uid: String? = null,
        var sessionId: String? = null, var deviceId: String? = null,
    )

    class Session(val id: String, val uid: String, val deviceId: String, val deviceName: String, val client: String, var active: Boolean = true, var heartbeats: Int = 0)

    class User(val uid: String, val email: String, val name: String, val photoUrl: String? = null, var tokensValidAfter: Long = 0)

    private class IdToken(val uid: String, val issuedAt: Long, val expiresAt: Long)

    val links = mutableListOf<Link>()
    val sessions = mutableMapOf<String, Session>()
    val users = mutableMapOf("u1" to User("u1", "ana@example.com", "Ana"))
    val requests = mutableListOf<Request>()
    /** When each poll arrived (the fake's clock). */
    val pollTimes = mutableListOf<Long>()
    var refreshes = 0
        private set

    // knobs
    var interval = 3
    var linkLifetimeMs = 600_000L
    var idTokenLifetimeSeconds = 3600L
    /** The next polls answer `429 slow_down`. */
    var slowDownPolls = 0
    /** While true every call fails as if the network were down. */
    var offline = false
    /** The refresh endpoint's error (`INVALID_REFRESH_TOKEN`, ...), or null to answer. */
    var refreshFailure: String? = null

    private val customTokens = mutableMapOf<String, String>()
    private val refreshTokens = mutableMapOf<String, String>()
    private val idTokens = mutableMapOf<String, IdToken>()
    private var counter = 0

    // ---- what the web (a signed-in user) and an admin do ---------------------------------------

    fun link(code: String): Link = links.first { it.code.replace("-", "") == code.replace("-", "").uppercase() }

    fun approve(code: String, uid: String = "u1") {
        val l = link(code)
        check(l.status == "pending") { "link is ${l.status}" }
        val deviceId = "dev_${++counter}"
        val s = Session("ses_${++counter}", uid, deviceId, l.device["name"]?.jsonPrimitive?.content ?: "device", l.client)
        sessions[s.id] = s
        l.status = "approved"; l.uid = uid; l.sessionId = s.id; l.deviceId = deviceId
    }

    fun deny(code: String) {
        link(code).status = "denied"
    }

    /** "Sign out" of one session from the web. */
    fun revokeSession(id: String) {
        sessions[id]?.active = false
    }

    /** "Sign out everywhere". */
    fun revokeAll(uid: String) {
        users.getValue(uid).tokensValidAfter = now()
        sessions.values.filter { it.uid == uid }.forEach { it.active = false }
        refreshTokens.entries.removeAll { it.value == uid }
    }

    /** Forgets every ID token (as if the server's clock ran ahead), so the next call is unauthenticated. */
    fun forgetIdTokens() = idTokens.clear()

    fun activeSessions(): List<Session> = sessions.values.filter { it.active }

    // ---- the HTTP side ---------------------------------------------------------------------------

    fun handle(r: Request): Response {
        requests += r
        val p = r.path
        return when {
            r.method == "POST" && p == "/v1/link/start" -> linkStart(r)
            r.method == "POST" && p == "/v1/link/poll" -> linkPoll(r)
            r.method == "POST" && p.startsWith("/v1/link/") && p.endsWith("/approve") -> webDecide(r, approve = true)
            r.method == "POST" && p.startsWith("/v1/link/") && p.endsWith("/deny") -> webDecide(r, approve = false)
            r.method == "POST" && p == "/v1/sessions/current/heartbeat" -> withSession(r) { s ->
                s.heartbeats++
                Response(200, buildJsonObject { put("session", sessionJson(s)) }.toString())
            }
            r.method == "DELETE" && p == "/v1/sessions/current" -> withSession(r) { s ->
                s.active = false
                Response(204)
            }
            r.method == "POST" && p == "/v1/accounts:signInWithCustomToken" -> signInWithCustomToken(r)
            r.method == "POST" && p == "/v1/token" -> refresh(r)
            r.method == "POST" && p == "/v1/accounts:lookup" -> lookup(r)
            else -> error(404, "not_found", "no route ${r.method} $p")
        }
    }

    private fun linkStart(r: Request): Response {
        val body = AccountJson.parseToJsonElement(r.body).jsonObject
        val n = ++counter
        val code = "WDJB-" + (1000 + n).toString().map { "BCDFGHJKLM"[it - '0'] }.joinToString("")
        val l = Link("lnk_$n", "sec_$n", code, body.getValue("client").jsonPrimitive.content, body.getValue("device").jsonObject, now() + linkLifetimeMs)
        links += l
        return Response(201, buildJsonObject {
            put("link_id", l.id)
            put("poll_secret", l.secret)
            put("user_code", l.code)
            put("verification_url", "$webBase/link")
            put("verification_url_complete", "$webBase/link?code=${l.code}")
            put("expires_at", kotlin.time.Instant.fromEpochMilliseconds(l.expiresAt).toString())
            put("interval", interval)
        }.toString())
    }

    private fun linkPoll(r: Request): Response {
        pollTimes += now()
        val body = AccountJson.parseToJsonElement(r.body).jsonObject
        val l = links.firstOrNull {
            it.id == body["link_id"]?.jsonPrimitive?.content && it.secret == body["poll_secret"]?.jsonPrimitive?.content
        } ?: return error(404, "not_found", "unknown link")
        if (slowDownPolls > 0) {
            slowDownPolls--
            return error(429, "slow_down", "polling faster than interval")
        }
        if (l.status == "pending" && now() > l.expiresAt) l.status = "expired"
        return when (l.status) {
            "approved" -> {
                l.status = "consumed"
                val token = "custom_${++counter}"
                customTokens[token] = l.uid!!
                val s = sessions.getValue(l.sessionId!!)
                Response(200, buildJsonObject {
                    put("status", "approved")
                    put("custom_token", token)
                    put("session", sessionJson(s))
                    put("device", buildJsonObject { put("id", s.deviceId); put("name", s.deviceName) })
                }.toString())
            }
            else -> Response(200, buildJsonObject { put("status", l.status) }.toString())
        }
    }

    /** The web's approve/deny; the fake takes `Authorization: Bearer web:<uid>`. */
    private fun webDecide(r: Request, approve: Boolean): Response {
        val uid = r.headers["authorization"]?.removePrefix("Bearer web:") ?: return error(401, "unauthenticated", "no token")
        val code = r.path.removePrefix("/v1/link/").substringBefore('/')
        val l = links.firstOrNull { it.code.replace("-", "") == code.replace("-", "").uppercase() } ?: return error(404, "not_found", "unknown code")
        if (now() > l.expiresAt) return error(410, "expired", "expired")
        if (l.status != "pending") return error(409, "conflict", "link is ${l.status}")
        if (approve) approve(l.code, uid) else deny(l.code)
        return Response(200, buildJsonObject { put("status", if (approve) "approved" else "denied") }.toString())
    }

    private fun withSession(r: Request, then: (Session) -> Response): Response {
        val token = r.headers["authorization"]?.removePrefix("Bearer ")
        val id = idTokens[token] ?: return error(401, "unauthenticated", "bad token")
        if (id.expiresAt <= now()) return error(401, "unauthenticated", "expired token")
        val user = users.getValue(id.uid)
        if (user.tokensValidAfter > id.issuedAt) return error(401, "token_revoked", "signed out everywhere")
        val s = sessions[r.headers["x-cavchat-session"]]
        if (s == null || s.uid != id.uid || !s.active) return error(401, "session_revoked", "This session was signed out.")
        return then(s)
    }

    private fun sessionJson(s: Session) = buildJsonObject {
        put("id", s.id)
        put("device_id", s.deviceId)
        put("device_name", s.deviceName)
        put("client", s.client)
        put("product", "cavchat")
        put("active", s.active)
    }

    // ---- Firebase --------------------------------------------------------------------------------

    private fun signInWithCustomToken(r: Request): Response {
        val token = AccountJson.parseToJsonElement(r.body).jsonObject["token"]?.jsonPrimitive?.content
        val uid = customTokens.remove(token) ?: return firebaseError("INVALID_CUSTOM_TOKEN")
        val (id, refresh) = issue(uid)
        return Response(200, buildJsonObject {
            put("idToken", id)
            put("refreshToken", refresh)
            put("expiresIn", idTokenLifetimeSeconds.toString())
        }.toString())
    }

    private fun refresh(r: Request): Response {
        refreshes++
        refreshFailure?.let { return firebaseError(it) }
        val form = r.body.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        if (form["grant_type"] != "refresh_token") return firebaseError("INVALID_GRANT_TYPE")
        val uid = refreshTokens[form["refresh_token"]] ?: return firebaseError("INVALID_REFRESH_TOKEN")
        val id = newIdToken(uid)
        return Response(200, buildJsonObject {
            put("id_token", id)
            put("refresh_token", form.getValue("refresh_token"))
            put("expires_in", idTokenLifetimeSeconds.toString())
            put("user_id", uid)
        }.toString())
    }

    private fun lookup(r: Request): Response {
        val token = AccountJson.parseToJsonElement(r.body).jsonObject["idToken"]?.jsonPrimitive?.content
        val id = idTokens[token] ?: return firebaseError("INVALID_ID_TOKEN")
        val u = users.getValue(id.uid)
        return Response(200, buildJsonObject {
            put("users", buildJsonArray {
                add(buildJsonObject {
                    put("localId", u.uid)
                    put("email", u.email)
                    put("displayName", u.name)
                    u.photoUrl?.let { put("photoUrl", it) }
                })
            })
        }.toString())
    }

    private fun issue(uid: String): Pair<String, String> {
        val refresh = "refresh_${++counter}"
        refreshTokens[refresh] = uid
        return newIdToken(uid) to refresh
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    private fun newIdToken(uid: String): String {
        val payload = buildJsonObject { put("sub", uid); put("n", ++counter) }.toString()
        val b64 = kotlin.io.encoding.Base64.UrlSafe.withPadding(kotlin.io.encoding.Base64.PaddingOption.ABSENT).encode(payload.encodeToByteArray())
        val token = "eyJhbGciOiJSUzI1NiJ9.$b64.sig"
        idTokens[token] = IdToken(uid, now(), now() + idTokenLifetimeSeconds * 1000)
        return token
    }

    private fun error(status: Int, code: String, message: String) =
        Response(status, buildJsonObject { put("error", buildJsonObject { put("code", code); put("message", message) }) }.toString())

    private fun firebaseError(message: String) =
        Response(400, buildJsonObject { put("error", buildJsonObject { put("code", 400); put("message", message) }) }.toString())

    /** A Ktor client whose every call lands here. */
    fun httpClient(dispatcher: CoroutineDispatcher? = null): HttpClient = HttpClient(MockEngine) {
        engine {
            dispatcher?.let { this.dispatcher = it }
            addHandler { req ->
                if (offline) throw kotlinx.io.IOException("offline")
                val body = req.body.toByteArray().decodeToString()
                val res = handle(
                    Request(
                        method = req.method.value,
                        path = req.url.encodedPath,
                        query = req.url.parameters.entries().associate { it.key to it.value.first() },
                        headers = req.headers.entries().associate { it.key.lowercase() to it.value.first() } +
                            (req.body.contentType?.let { mapOf("content-type" to it.toString()) } ?: emptyMap()),
                        body = body,
                    ),
                )
                respond(res.body, HttpStatusCode.fromValue(res.status), headersOf("Content-Type", "application/json"))
            }
        }
    }
}

/** A [SecureStore] in memory. */
class MemoryStore(var value: String? = null) : SecureStore {
    var writes = 0
    override fun read(): String? = value
    override fun write(value: String) { this.value = value; writes++ }
    override fun clear() { value = null }
}
