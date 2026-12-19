package com.bitlakelab.cavchat.support

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * [SupportClient] over Ktor: the widget endpoint with the product's public key, JSON for a ticket
 * alone and multipart (a `ticket` part and up to five `images`) with images, as the web widget
 * sends them. Support's answers become a [SupportResult]; no failure is thrown.
 */
class KtorSupportClient(private val http: HttpClient, private val config: SupportConfig) : SupportClient {

    override suspend fun submit(ticket: NewTicket, images: List<ReportImage>, idToken: IdTokenSource?): SupportResult {
        val token = idToken?.token(refresh = false) ?: return post(ticket, images, null)
        val first = post(ticket, images, token)
        if (!first.tokenRejected()) return first
        // expired on the way, or a clock off: once more with a new token
        val fresh = idToken.token(refresh = true) ?: return post(ticket, images, null)
        val second = post(ticket, images, fresh)
        if (!second.tokenRejected()) return second
        // Support will not take this sign-in at all: the report still goes, as the reporter typed
        // in the ticket, where the product takes anonymous reports
        return post(ticket, images, null).let { if (it.signInRequired()) second else it }
    }

    private fun SupportResult.tokenRejected() = this is SupportResult.Failed && error == SupportError.TokenRejected
    private fun SupportResult.signInRequired() = this is SupportResult.Failed && error == SupportError.SignInRequired

    private suspend fun post(ticket: NewTicket, images: List<ReportImage>, idToken: String?): SupportResult = try {
        val json = WireJson.encodeToString(NewTicket.serializer(), ticket)
        val response = http.post(config.ticketsUrl) {
            header(SUPPORT_KEY, config.publicKey)
            header(HttpHeaders.Accept, "application/json")
            if (idToken != null) header(FIREBASE_TOKEN, idToken)
            if (images.isEmpty()) {
                setBody(TextContent(json, ContentType.Application.Json))
            } else {
                setBody(
                    MultiPartFormDataContent(
                        formData {
                            append("ticket", json, Headers.build { append(HttpHeaders.ContentType, "application/json") })
                            images.take(SupportLimits.MAX_IMAGES).forEach { image ->
                                append(
                                    "images", image.bytes,
                                    Headers.build {
                                        append(HttpHeaders.ContentType, image.mime)
                                        append(HttpHeaders.ContentDisposition, "filename=\"${fileName(image.name)}\"")
                                    },
                                )
                            }
                        },
                    ),
                )
            }
        }
        read(response)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        SupportResult.Failed(SupportError.Network)
    }

    private suspend fun read(response: HttpResponse): SupportResult {
        val text = runCatching { response.bodyAsText() }.getOrDefault("")
        if (response.status.isSuccess()) {
            val reply = runCatching { WireJson.decodeFromString(TicketReply.serializer(), text) }.getOrNull()
                ?: return SupportResult.Failed(SupportError.Server(response.status.value))
            val link = reply.link?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: reply.ticketKey?.takeIf { it.isNotBlank() && reply.id.isNotBlank() }?.let { config.ticketLink(reply.id, it) }
            return SupportResult.Sent(SubmittedTicket(reply.number, reply.reference ?: "#${reply.number}", link))
        }
        val problem = runCatching { WireJson.decodeFromString(ProblemReply.serializer(), text) }.getOrNull()
        return SupportResult.Failed(
            SupportErrors.of(response.status.value, problem?.code, problem?.fields?.keys.orEmpty(), response.headers[HttpHeaders.RetryAfter]),
        )
    }

    /** A filename safe inside the part's header. */
    private fun fileName(name: String): String =
        name.filter { it.isLetterOrDigit() || it in "._- " }.take(60).ifBlank { "image" }

    @Serializable
    private data class TicketReply(
        val id: String = "",
        val number: Int = 0,
        val reference: String? = null,
        val link: String? = null,
        val ticketKey: String? = null,
    )

    @Serializable
    private data class ProblemReply(val code: String? = null, val fields: Map<String, List<String>>? = null)

    companion object {
        const val SUPPORT_KEY = "X-Support-Key"
        const val FIREBASE_TOKEN = "X-Firebase-Token"

        /** Connecting may take a while on a phone's network; five images take longer to go up. */
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val SOCKET_TIMEOUT_MS = 30_000L
        const val REQUEST_TIMEOUT_MS = 120_000L

        private val WireJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

        /** The client reports go through: its own timeouts, nothing shared with the model downloads. */
        fun create(config: SupportConfig): KtorSupportClient = KtorSupportClient(
            HttpClient {
                expectSuccess = false
                install(HttpTimeout) {
                    connectTimeoutMillis = CONNECT_TIMEOUT_MS
                    socketTimeoutMillis = SOCKET_TIMEOUT_MS
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                }
            },
            config,
        )
    }
}

/** How Support's error answers (`{ status, code, message, fields }`) read for the app. */
internal object SupportErrors {
    fun of(status: Int, code: String?, fields: Set<String>, retryAfter: String?): SupportError = when {
        status == 429 -> SupportError.RateLimited(retryAfter?.trim()?.toLongOrNull())
        code == "support.disabled" -> SupportError.Unavailable
        status == 401 && code == "widget.reporter_required" -> SupportError.SignInRequired
        status == 401 && code == "firebase.token_invalid" -> SupportError.TokenRejected
        status == 401 -> SupportError.Unauthorized
        status == 403 -> SupportError.Unavailable
        status == 413 -> SupportError.ImagesRejected
        status == 400 || status == 422 -> when {
            fields.any { it.endsWith("email") } -> SupportError.InvalidEmail
            fields.any { it.startsWith("images") } || code?.startsWith("ticket.image") == true -> SupportError.ImagesRejected
            else -> SupportError.Rejected(fields)
        }
        else -> SupportError.Server(status)
    }
}
