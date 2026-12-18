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
internal data class LinkStartRequest(val client: String, val device: DeviceInfo)

@Serializable
data class LinkStart(
    @SerialName("link_id") val linkId: String,
    @SerialName("poll_secret") val pollSecret: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_url") val verificationUrl: String,
    @SerialName("verification_url_complete") val verificationUrlComplete: String,
    @SerialName("expires_at") val expiresAt: String,
    val interval: Int = 5,
)

@Serializable
internal data class LinkPollRequest(@SerialName("link_id") val linkId: String, @SerialName("poll_secret") val pollSecret: String)

@Serializable
data class LinkPoll(
    val status: String,
    @SerialName("custom_token") val customToken: String? = null,
    val session: CloudSession? = null,
    val device: CloudDevice? = null,
)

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

/** A non-2xx answer of the API: [code] is the contract's error code (`session_revoked`, ...). */
class CloudApiException(val status: Int, val code: String, message: String) : Exception(message)

/** What a signed-in call carries. */
data class CloudAuth(val idToken: String, val sessionId: String)

/**
 * The CavChat Cloud API (docs/API.md of cavchat-cloud): the device link and the current
 * session. Nothing here runs unless the user signs in.
 */
class CloudApi(
    private val http: HttpClient,
    baseUrl: String,
    private val client: String,
    private val version: String,
) {
    private val base = baseUrl.trimEnd('/')

    suspend fun startLink(device: DeviceInfo): LinkStart =
        AccountJson.decodeFromString(
            LinkStart.serializer(),
            call(HttpMethod.Post, "/v1/link/start", null, AccountJson.encodeToString(LinkStartRequest.serializer(), LinkStartRequest(client, device))),
        )

    suspend fun pollLink(linkId: String, pollSecret: String): LinkPoll =
        AccountJson.decodeFromString(
            LinkPoll.serializer(),
            call(HttpMethod.Post, "/v1/link/poll", null, AccountJson.encodeToString(LinkPollRequest.serializer(), LinkPollRequest(linkId, pollSecret))),
        )

    suspend fun heartbeat(auth: CloudAuth, appVersion: String): CloudSession? {
        val body = AccountJson.encodeToString(HeartbeatRequest.serializer(), HeartbeatRequest(appVersion))
        val text = call(HttpMethod.Post, "/v1/sessions/current/heartbeat", auth, body)
        return runCatching { AccountJson.decodeFromString(SessionEnvelope.serializer(), text).session }.getOrNull()
    }

    suspend fun endCurrentSession(auth: CloudAuth) {
        call(HttpMethod.Delete, "/v1/sessions/current", auth, null)
    }

    private suspend fun call(method: HttpMethod, path: String, auth: CloudAuth?, body: String?): String {
        val response = http.request(base + path) {
            this.method = method
            header("X-CavChat-Client", client)
            header("X-CavChat-Version", version)
            if (auth != null) {
                header(HttpHeaders.Authorization, "Bearer ${auth.idToken}")
                header("X-CavChat-Session", auth.sessionId)
            }
            if (body != null) setBody(TextContent(body, ContentType.Application.Json))
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val error = runCatching { AccountJson.decodeFromString(ApiErrorBody.serializer(), text).error }.getOrNull()
            throw CloudApiException(
                response.status.value,
                error?.code.orEmpty(),
                error?.message?.takeIf { it.isNotBlank() } ?: "HTTP ${response.status.value}",
            )
        }
        return text
    }
}
