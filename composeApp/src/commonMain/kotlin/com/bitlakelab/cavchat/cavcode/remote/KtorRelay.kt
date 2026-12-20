package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.account.CloudApi
import com.bitlakelab.cavchat.account.CloudAuth
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** An HTTP client for the relay's WebSockets: no request timeout, a socket lives for hours. */
fun relayHttpClient(): HttpClient = HttpClient {
    install(WebSockets)
    install(HttpTimeout) { connectTimeoutMillis = 10_000 }
}

/**
 * Client sockets to `GET /v1/remote/hosts/{id}/connect`, signed in like every other account call
 * (Bearer ID token, `X-CavChat-Session`, the client headers). [auth] gives a fresh token, or null
 * when signed out.
 */
class KtorRelayTransport(
    private val http: HttpClient,
    private val cloud: CloudApi,
    private val auth: suspend () -> CloudAuth?,
) : RelayTransport {
    override suspend fun connect(hostId: String): RelaySocket {
        val a = auth() ?: throw RelayRefused(401, "Signed out")
        val url = cloud.base.replaceFirst("http", "ws") + "/v1/remote/hosts/$hostId/connect"
        val session = try {
            http.webSocketSession(url) {
                header("X-CavChat-Client", cloud.client)
                header("X-CavChat-Version", cloud.version)
                header(HttpHeaders.Authorization, "Bearer ${a.idToken}")
                header("X-CavChat-Session", a.sessionId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw RelayRefused(upgradeStatus(e.message), e.message ?: e::class.simpleName.orEmpty())
        }
        val incoming = Channel<String>(Channel.UNLIMITED)
        session.launch {
            try {
                for (frame in session.incoming) if (frame is Frame.Text) incoming.send(frame.readText())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                incoming.close()
            }
        }
        return object : RelaySocket {
            override val incoming: ReceiveChannel<String> = incoming
            override suspend fun send(text: String) {
                try {
                    session.send(Frame.Text(text))
                } catch (e: CancellationException) {
                    // Ktor closes an ended session's outgoing channel with a CancellationException:
                    // unless this caller was cancelled, the socket ended, and a caller that took it for
                    // its own cancellation would stop where it should fall back
                    currentCoroutineContext().ensureActive()
                    throw RelayClosed("The relay connection closed.", e)
                } catch (e: ClosedSendChannelException) {
                    throw RelayClosed("The relay connection closed.", e)
                }
            }
            override suspend fun close(code: Int, reason: String) {
                runCatching { session.close(CloseReason(code.toShort(), reason)) }
            }
            override suspend fun closeCode(): Int? =
                withTimeoutOrNull(2_000) { runCatching { session.closeReason.await() }.getOrNull() }?.code?.toInt()
        }
    }
}

/**
 * The status of a refused WebSocket upgrade, from the engine's message: OkHttp's "Expected HTTP
 * 101 response but was '404 Not Found'", Ktor's "expected status code 101 but was 401", or a
 * "status code"/"HTTP/1.1" followed by one. Only a number right after such words counts, never
 * one in an address (":443"), and only 4xx and 5xx.
 */
internal fun upgradeStatus(message: String?): Int? {
    if (message.isNullOrEmpty()) return null
    return UPGRADE_STATUS.findAll(message).mapNotNull { it.groupValues[1].toIntOrNull() }.firstOrNull { it in 400..599 }
}

private val UPGRADE_STATUS = Regex("""(?i)(?:but was|status(?: code)?|response code|HTTP/\d(?:\.\d)?)\s*[:=]?\s*'?(\d{3})(?!\d)""")
