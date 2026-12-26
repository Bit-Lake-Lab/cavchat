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
 * The CavChat Cloud API's session endpoints (cavchat-cloud docs/API.md) and four Firebase
 * Authentication REST calls (custom-token sign-in, refresh, lookup, revoking Apple tokens), in memory. The unit tests
 * reach it through Ktor's MockEngine, the JVM end-to-end test through a real HTTP server
 * (MockCloudServer). [customToken] stands in for the provider's sign-in.
 */
class FakeCloud(private val now: () -> Long, var webBase: String = "https://cavchat.test") {
    data class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: String)
    data class Response(val status: Int, val body: String = "")

    class Session(
        val id: String, val uid: String, val deviceId: String, val deviceName: String, val client: String,
        val product: String, val device: JsonObject, var active: Boolean = true, var heartbeats: Int = 0,
    )

    class User(
        val uid: String, val email: String, val name: String, val photoUrl: String? = null, var tokensValidAfter: Long = 0,
        /** The linked identity providers, as lookup's `providerUserInfo` lists them. */
        val providers: List<String> = listOf("google.com"),
    )

    private class IdToken(val uid: String, val issuedAt: Long, val expiresAt: Long)

    val sessions = mutableMapOf<String, Session>()
    val users = mutableMapOf("u1" to User("u1", "ana@example.com", "Ana"))
    val requests = mutableListOf<Request>()
    var refreshes = 0
        private set

    // knobs
    var idTokenLifetimeSeconds = 3600L
    /** While true every call fails as if the network were down. */
    var offline = false
    /** The refresh endpoint's error (`INVALID_REFRESH_TOKEN`, ...), or null to answer. */
    var refreshFailure: String? = null
    /** revokeToken's error (status and message), or null to revoke. */
    var revokeFailure: Pair<Int, String>? = null
    /** How long revokeToken takes to answer (virtual time in the unit tests). */
    var revokeDelayMillis = 0L
    /** The Apple authorization codes revokeToken took, per uid. */
    val revokedAppleCodes = mutableListOf<Pair<String, String>>()

    private val customTokens = mutableMapOf<String, String>()
    private val refreshTokens = mutableMapOf<String, String>()
    private val idTokens = mutableMapOf<String, IdToken>()
    private var counter = 0

    // ---- what the web (a signed-in user) and an admin do ---------------------------------------

    /** A custom token for [uid]: what the provider's sign-in gives in these tests. */
    fun customToken(uid: String = "u1"): String {
        val token = "custom_${++counter}"
        customTokens[token] = uid
        return token
    }

    /** Deletes the user, as `DELETE /v1/me` or the Firebase console does. */
    fun deleteUser(uid: String) {
        users.remove(uid)
        sessions.values.filter { it.uid == uid }.forEach { it.active = false }
        refreshTokens.entries.removeAll { it.value == uid }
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
            r.method == "POST" && p == "/v1/sessions" -> openSession(r)
            r.method == "POST" && p == "/v1/sessions/current/heartbeat" -> withSession(r) { s ->
                s.heartbeats++
                Response(200, buildJsonObject { put("session", sessionJson(s)) }.toString())
            }
            r.method == "DELETE" && p == "/v1/sessions/current" -> withSession(r) { s ->
                s.active = false
                Response(204)
            }
            r.method == "DELETE" && p == "/v1/me" -> withSession(r) { s ->
                deleteUser(s.uid)
                Response(204)
            }
            r.method == "POST" && p == "/v1/accounts:signInWithCustomToken" -> signInWithCustomToken(r)
            r.method == "POST" && p == "/v1/token" -> refresh(r)
            r.method == "POST" && p == "/v1/accounts:lookup" -> lookup(r)
            r.method == "POST" && p == "/v2/accounts:revokeToken" -> revokeToken(r)
            else -> error(404, "not_found", "no route ${r.method} $p")
        }
    }

    /** `POST /v1/sessions`: a new session for this device; it replaces the device's previous one. */
    private fun openSession(r: Request): Response {
        val id = idTokens[r.headers["authorization"]?.removePrefix("Bearer ")] ?: return error(401, "unauthenticated", "bad token")
        if (id.expiresAt <= now()) return error(401, "unauthenticated", "expired token")
        val user = users[id.uid] ?: return error(401, "unauthenticated", "no such user")
        if (user.tokensValidAfter > id.issuedAt) return error(401, "token_revoked", "signed out everywhere")
        val body = AccountJson.parseToJsonElement(r.body).jsonObject
        val client = body["client"]?.jsonPrimitive?.content.orEmpty()
        val device = body["device"]?.jsonObject ?: return error(400, "invalid_request", "device is required.")
        if (client !in setOf("android", "ios", "macos", "windows", "linux", "web", "cli")) return error(400, "invalid_request", "bad client")
        val installation = device["installation_id"]?.jsonPrimitive?.content
        val deviceId = sessions.values.firstOrNull { it.uid == id.uid && it.device["installation_id"]?.jsonPrimitive?.content == installation }?.deviceId
            ?: "dev_${++counter}"
        val product = body["product"]?.jsonPrimitive?.content ?: "cavchat"
        sessions.values.filter { it.deviceId == deviceId && it.client == client && it.product == product }.forEach { it.active = false }
        val s = Session("ses_${++counter}", id.uid, deviceId, device["name"]?.jsonPrimitive?.content ?: "device", client, product, device)
        sessions[s.id] = s
        return Response(201, buildJsonObject {
            put("session", sessionJson(s))
            put("device", buildJsonObject { put("id", s.deviceId); put("name", s.deviceName) })
        }.toString())
    }

    private fun withSession(r: Request, then: (Session) -> Response): Response {
        val token = r.headers["authorization"]?.removePrefix("Bearer ")
        val id = idTokens[token] ?: return error(401, "unauthenticated", "bad token")
        if (id.expiresAt <= now()) return error(401, "unauthenticated", "expired token")
        val user = users[id.uid] ?: return error(401, "unauthenticated", "no such user")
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
        put("product", s.product)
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
        val u = users[id.uid] ?: return firebaseError("USER_NOT_FOUND")
        return Response(200, buildJsonObject {
            put("users", buildJsonArray {
                add(buildJsonObject {
                    put("localId", u.uid)
                    put("email", u.email)
                    put("displayName", u.name)
                    u.photoUrl?.let { put("photoUrl", it) }
                    put("providerUserInfo", buildJsonArray {
                        u.providers.forEach { provider -> add(buildJsonObject { put("providerId", provider); put("rawId", "${provider}-${u.uid}") }) }
                    })
                })
            })
        }.toString())
    }

    /**
     * Identity Platform's `accounts:revokeToken` as Firebase answers it: the user's ID token, an
     * Apple authorization code, and a user linked to Apple (otherwise `INVALID_ACTION`).
     */
    private fun revokeToken(r: Request): Response {
        if (r.query["key"].isNullOrBlank()) return firebaseError("API key not valid. Please pass a valid API key.")
        revokeFailure?.let { (status, message) -> return firebaseError(message, status) }
        val body = AccountJson.parseToJsonElement(r.body).jsonObject
        val id = idTokens[body["idToken"]?.jsonPrimitive?.content] ?: return firebaseError("INVALID_ID_TOKEN")
        if (id.expiresAt <= now()) return firebaseError("TOKEN_EXPIRED")
        val u = users[id.uid] ?: return firebaseError("USER_NOT_FOUND")
        if (body["providerId"]?.jsonPrimitive?.content != "apple.com") return firebaseError("INVALID_PROVIDER_ID")
        if (body["tokenType"]?.jsonPrimitive?.content != "CODE") return firebaseError("INVALID_TOKEN_TYPE")
        val code = body["token"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return firebaseError("MISSING_TOKEN")
        if ("apple.com" !in u.providers) return firebaseError("INVALID_ACTION : unable to find fed record under provider apple.com")
        revokedAppleCodes += u.uid to code
        return Response(200, "{}")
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

    private fun firebaseError(message: String, status: Int = 400) =
        Response(status, buildJsonObject { put("error", buildJsonObject { put("code", status); put("message", message) }) }.toString())

    /** A Ktor client whose every call lands here. */
    fun httpClient(dispatcher: CoroutineDispatcher? = null): HttpClient = HttpClient(MockEngine) {
        engine {
            dispatcher?.let { this.dispatcher = it }
            addHandler { req ->
                if (offline) throw kotlinx.io.IOException("offline")
                if (req.url.encodedPath == "/v2/accounts:revokeToken" && revokeDelayMillis > 0) kotlinx.coroutines.delay(revokeDelayMillis)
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
