package com.bitlakelab.cavchat.account

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** JSON as the CavChat Cloud API and Firebase speak it: unknown fields are ignored. */
internal val AccountJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

/** The computer list: a field one computer leaves null takes its default instead of hiding every computer. */
private val HostListJson = Json(AccountJson) { coerceInputValues = true }

/** The device object of the contract: what the account page shows for this installation. */
@Serializable
data class DeviceInfo(
    @SerialName("installation_id") val installationId: String,
    val platform: String,
    val name: String,
    val model: String? = null,
    @SerialName("os_version") val osVersion: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
) {
    /** Within the contract's limits: name 1–60 characters, model and OS 60, app version 30. */
    fun clean(): DeviceInfo = copy(
        name = name.trim().take(60).ifBlank { platform },
        model = model?.trim()?.take(60)?.ifBlank { null },
        osVersion = osVersion?.trim()?.take(60)?.ifBlank { null },
        appVersion = appVersion?.trim()?.take(30)?.ifBlank { null },
    )
}

@Serializable
internal data class OpenSessionRequest(val client: String, val product: String, val device: DeviceInfo)

/** `POST /v1/sessions`: the session opened for this device, and the device as the account lists it. */
@Serializable
data class OpenedSession(val session: CloudSession, val device: CloudDevice? = null)

@Serializable
data class CloudSession(
    val id: String,
    @SerialName("device_id") val deviceId: String? = null,
    @SerialName("device_name") val deviceName: String? = null,
    val active: Boolean = true,
)

@Serializable
data class CloudDevice(val id: String, val name: String? = null)

@Serializable
internal data class HeartbeatRequest(@SerialName("app_version") val appVersion: String)

@Serializable
internal data class SessionEnvelope(val session: CloudSession? = null)

@Serializable
internal data class ApiErrorBody(val error: ApiErrorDetail? = null)

@Serializable
internal data class ApiErrorDetail(val code: String = "", val message: String = "")

/**
 * A non-2xx answer of the API: [code] is the contract's error code (`session_revoked`, ...);
 * [retryAfterSeconds] is the `Retry-After` it gave (seconds), if any.
 */
class CloudApiException(
    val status: Int,
    val code: String,
    message: String,
    val retryAfterSeconds: Long? = null,
) : Exception(message)

/** `POST /v1/remote/certificate`'s answer (DIRECT.md §5.2); its `authorities` are never trusted. */
@Serializable
data class IssuedCertificate(
    val certificate: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("discovery_key") val discoveryKey: String,
)

@Serializable
internal data class RevocationList(val revoked: List<String> = emptyList())

/** What a signed-in call carries. */
data class CloudAuth(val idToken: String, val sessionId: String)

/**
 * The CavChat Cloud API (docs/API.md of cavchat-cloud): this device's session. Nothing here
 * runs unless the user signs in.
 */
class CloudApi(
    private val http: HttpClient,
    baseUrl: String,
    internal val client: String,
    internal val version: String,
) {
    internal val base = baseUrl.trimEnd('/')

    /** Opens this device's CavChat session with a Firebase ID token, as the web does after sign-in. */
    suspend fun openSession(idToken: String, device: DeviceInfo): OpenedSession =
        AccountJson.decodeFromString(
            OpenedSession.serializer(),
            call(
                HttpMethod.Post, "/v1/sessions", idToken, null,
                AccountJson.encodeToString(OpenSessionRequest.serializer(), OpenSessionRequest(client, PRODUCT, device)),
            ),
        )

    suspend fun heartbeat(auth: CloudAuth, appVersion: String): CloudSession? {
        val body = AccountJson.encodeToString(HeartbeatRequest.serializer(), HeartbeatRequest(appVersion))
        val text = call(HttpMethod.Post, "/v1/sessions/current/heartbeat", auth.idToken, auth.sessionId, body)
        return runCatching { AccountJson.decodeFromString(SessionEnvelope.serializer(), text).session }.getOrNull()
    }

    suspend fun endCurrentSession(auth: CloudAuth) {
        call(HttpMethod.Delete, "/v1/sessions/current", auth.idToken, auth.sessionId, null)
    }

    /**
     * Deletes the account: the Firebase user, and the sessions, devices and links the cloud keeps
     * (cavchat-cloud docs/API.md, `DELETE /v1/me`).
     */
    suspend fun deleteAccount(auth: CloudAuth) {
        call(HttpMethod.Delete, "/v1/me", auth.idToken, auth.sessionId, null)
    }

    /** The account's computers running CavCode with remote on (cavchat-cloud docs/API.md). */
    suspend fun remoteHosts(auth: CloudAuth): List<com.bitlakelab.cavchat.cavcode.RemoteHost> =
        HostListJson.decodeFromString(
            com.bitlakelab.cavchat.cavcode.RemoteHostList.serializer(),
            call(HttpMethod.Get, "/v1/remote/hosts", auth.idToken, auth.sessionId, null),
        ).hosts

    /**
     * A certificate for this device's p2p key (DIRECT.md §5.2): [proof] is the engine's
     * `cert_proof` answer, the request body as it is.
     */
    suspend fun remoteCertificate(auth: CloudAuth, proof: String): IssuedCertificate =
        AccountJson.decodeFromString(
            IssuedCertificate.serializer(),
            call(HttpMethod.Post, "/v1/remote/certificate", auth.idToken, auth.sessionId, proof),
        )

    /** The account's sessions that ended in the last 7 days (DIRECT.md §5.2), at most [MAX_REVOKED]. */
    suspend fun remoteRevocations(auth: CloudAuth): List<String> =
        AccountJson.decodeFromString(
            RevocationList.serializer(),
            call(HttpMethod.Get, "/v1/remote/revocations", auth.idToken, auth.sessionId, null),
        ).revoked.take(MAX_REVOKED)

    private suspend fun call(method: HttpMethod, path: String, idToken: String?, sessionId: String?, body: String?): String {
        val response = http.request(base + path) {
            this.method = method
            header("X-CavChat-Client", client)
            header("X-CavChat-Version", version)
            if (idToken != null) header(HttpHeaders.Authorization, "Bearer $idToken")
            if (sessionId != null) header("X-CavChat-Session", sessionId)
            if (body != null) setBody(TextContent(body, ContentType.Application.Json))
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val error = runCatching { AccountJson.decodeFromString(ApiErrorBody.serializer(), text).error }.getOrNull()
            throw CloudApiException(
                response.status.value,
                error?.code.orEmpty(),
                error?.message?.takeIf { it.isNotBlank() } ?: "HTTP ${response.status.value}",
                retryAfterSeconds = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()?.takeIf { it >= 0 },
            )
        }
        return text
    }

    companion object {
        /** The product of the app's sessions (CavCode, the terminal program, opens `cavcode` ones). */
        const val PRODUCT = "cavchat"

        /** The most revoked sessions the engine takes (DIRECT.md §5.2). */
        const val MAX_REVOKED = 4096
    }
}
