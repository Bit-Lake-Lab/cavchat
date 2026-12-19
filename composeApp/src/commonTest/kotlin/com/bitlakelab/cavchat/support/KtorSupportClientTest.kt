package com.bitlakelab.cavchat.support

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KtorSupportClientTest {
    private val config = SupportConfig("https://support.example.com", "pk_0123456789abcdefXYZ")
    private val ticket = TicketPayload.build(
        ReportForm(ReportType.Bug, "It crashes", "When I open the picker.", name = "Ana", email = "ana@example.com"),
        ReportDetails("0.1.0", "CavChat/0.1.0 (macos 26.2; Mac16,7)", mapOf("platform" to "macos")),
        "en-US",
    )
    private val requests = mutableListOf<Captured>()

    private class Captured(val data: HttpRequestData, val body: String)

    private fun client(reply: MockRequestHandleScope.(Captured) -> HttpResponseData): KtorSupportClient {
        val engine = MockEngine { request ->
            val captured = Captured(request, request.body.toByteArray().decodeToString())
            requests += captured
            reply(captured)
        }
        return KtorSupportClient(HttpClient(engine) { expectSuccess = false; install(HttpTimeout) }, config)
    }

    private fun MockRequestHandleScope.json(status: HttpStatusCode, body: String, vararg headers: Pair<String, String>) =
        respond(body, status, headersOf(*(listOf(HttpHeaders.ContentType to listOf("application/json")) + headers.map { it.first to listOf(it.second) }).toTypedArray()))

    private val created = """{"id":"t-1","number":12,"reference":"#12","subject":"It crashes","ticketKey":"key/1"}"""

    @Test
    fun aTicketWithoutImagesGoesAsJsonWithTheProductKey() = runTest {
        val c = client { json(HttpStatusCode.Created, created) }
        val result = c.submit(ticket, emptyList(), idToken = null)
        assertEquals(SupportResult.Sent(SubmittedTicket(12, "#12", "https://support.example.com/t/t-1?k=key%2F1")), result)
        val r = requests.single()
        assertEquals(HttpMethod.Post, r.data.method)
        assertEquals("https://support.example.com/api/widget/v1/tickets", r.data.url.toString())
        assertEquals("pk_0123456789abcdefXYZ", r.data.headers["X-Support-Key"])
        assertNull(r.data.headers["X-Firebase-Token"])
        assertTrue(r.data.body.contentType.toString().startsWith("application/json"))
        val o = Json.parseToJsonElement(r.body).jsonObject
        assertEquals("It crashes", o["subject"]!!.jsonPrimitive.content)
        assertEquals("bug", o["category"]!!.jsonPrimitive.content)
        assertEquals("ana@example.com", o["reporter"]!!.jsonObject["email"]!!.jsonPrimitive.content)
    }

    @Test
    fun imagesGoAsMultipartBesideTheTicket() = runTest {
        val c = client { json(HttpStatusCode.Created, created) }
        val images = listOf(
            ReportImage("one.jpg", "image/jpeg", byteArrayOf(1, 2, 3)),
            ReportImage("two \"x\".png", "image/png", byteArrayOf(4, 5)),
        )
        c.submit(ticket, images, idToken = null)
        val r = requests.single()
        assertTrue(r.data.body.contentType.toString().startsWith("multipart/form-data"))
        val body = r.body
        assertTrue("name=\"ticket\"" in body, body)
        assertTrue("\"subject\":\"It crashes\"" in body)
        assertEquals(2, Regex("name=\"images\"").findAll(body).count())
        assertTrue("filename=\"one.jpg\"" in body)
        assertTrue("filename=\"two x.png\"" in body)
        assertTrue("Content-Type: image/png" in body)
    }

    @Test
    fun signedInTheRequestCarriesTheFirebaseToken() = runTest {
        val c = client { json(HttpStatusCode.Created, """{"id":"t-2","number":3,"reference":"#3","link":"https://support.example.com/t/t-2?k=abc"}""") }
        val result = c.submit(ticket, emptyList(), idToken = tokens("id-token-1"))
        assertEquals("id-token-1", requests.single().data.headers["X-Firebase-Token"])
        // the link Support gives wins over the one made here
        assertEquals(SupportResult.Sent(SubmittedTicket(3, "#3", "https://support.example.com/t/t-2?k=abc")), result)
    }

    /** Tokens handed out in turn, the last one again when they run out; `asked` says with which `refresh`. */
    private class Tokens(vararg val values: String?) : IdTokenSource {
        val asked = mutableListOf<Boolean>()
        override suspend fun token(refresh: Boolean): String? {
            asked += refresh
            return values[minOf(asked.size, values.size) - 1]
        }
    }

    private fun tokens(vararg values: String?) = Tokens(*values)

    private val tokenInvalid = """{"status":401,"code":"firebase.token_invalid","message":"The Firebase sign-in is invalid or expired."}"""

    @Test
    fun aRefusedTokenIsRefreshedAndTheReportSentAgainWithTheNewOne() = runTest {
        val c = client { r ->
            if (r.data.headers["X-Firebase-Token"] == "stale") json(HttpStatusCode.Unauthorized, tokenInvalid)
            else json(HttpStatusCode.Created, created)
        }
        val source = tokens("stale", "fresh")
        val result = c.submit(ticket, emptyList(), idToken = source)
        assertEquals(listOf(false, true), source.asked)
        assertEquals(listOf("stale", "fresh"), requests.map { it.data.headers["X-Firebase-Token"] })
        assertTrue(result is SupportResult.Sent)
    }

    @Test
    fun aSignInSupportNeverTakesSendsTheReportAsItsReporter() = runTest {
        val c = client { r ->
            if (r.data.headers["X-Firebase-Token"] != null) json(HttpStatusCode.Unauthorized, tokenInvalid)
            else json(HttpStatusCode.Created, created)
        }
        val result = c.submit(ticket, emptyList(), idToken = tokens("stale", "still-stale"))
        assertEquals(listOf("stale", "still-stale", null), requests.map { it.data.headers["X-Firebase-Token"] })
        assertTrue(result is SupportResult.Sent)
    }

    @Test
    fun whereReportsNeedASignInARefusedOneSaysSo() = runTest {
        val c = client { r ->
            if (r.data.headers["X-Firebase-Token"] != null) json(HttpStatusCode.Unauthorized, tokenInvalid)
            else json(HttpStatusCode.Unauthorized, """{"status":401,"code":"widget.reporter_required"}""")
        }
        assertEquals(SupportResult.Failed(SupportError.TokenRejected), c.submit(ticket, emptyList(), idToken = tokens("a", "b")))
        assertEquals(3, requests.size)
    }

    @Test
    fun aRefusedKeyIsNotRetried() = runTest {
        val c = client { json(HttpStatusCode.Unauthorized, """{"status":401,"code":"widget.key_invalid"}""") }
        assertEquals(SupportResult.Failed(SupportError.Unauthorized), c.submit(ticket, emptyList(), idToken = tokens("t")))
        assertEquals(1, requests.size)
    }

    @Test
    fun supportsRefusalsReadAsTheirCause() = runTest {
        suspend fun outcome(status: HttpStatusCode, body: String, vararg headers: Pair<String, String>): SupportResult {
            requests.clear()
            return client { json(status, body, *headers) }.submit(ticket, emptyList(), null)
        }
        assertEquals(SupportResult.Failed(SupportError.RateLimited(120)), outcome(HttpStatusCode.TooManyRequests, """{"status":429,"code":"rate_limited"}""", HttpHeaders.RetryAfter to "120"))
        assertEquals(SupportResult.Failed(SupportError.InvalidEmail), outcome(HttpStatusCode.BadRequest, """{"status":400,"code":"body.invalid","fields":{"reporter.email":["invalid"]}}"""))
        assertEquals(SupportResult.Failed(SupportError.ImagesRejected), outcome(HttpStatusCode.BadRequest, """{"status":400,"code":"ticket.image_too_large","fields":{"images":["a.jpg is over 2 MB"]}}"""))
        assertEquals(SupportResult.Failed(SupportError.Rejected(setOf("subject"))), outcome(HttpStatusCode.BadRequest, """{"status":400,"code":"ticket.invalid","fields":{"subject":["between 1 and 160 characters"]}}"""))
        assertEquals(SupportResult.Failed(SupportError.Unavailable), outcome(HttpStatusCode.Conflict, """{"status":409,"code":"support.disabled"}"""))
        assertEquals(SupportResult.Failed(SupportError.SignInRequired), outcome(HttpStatusCode.Unauthorized, """{"status":401,"code":"widget.reporter_required"}"""))
        assertEquals(SupportResult.Failed(SupportError.Unauthorized), outcome(HttpStatusCode.Unauthorized, """{"status":401,"code":"widget.key_invalid"}"""))
        assertEquals(SupportResult.Failed(SupportError.Unavailable), outcome(HttpStatusCode.Forbidden, """{"status":403}"""))
        assertEquals(SupportResult.Failed(SupportError.ImagesRejected), outcome(HttpStatusCode.PayloadTooLarge, "Request Entity Too Large"))
        assertEquals(SupportResult.Failed(SupportError.Server(502)), outcome(HttpStatusCode.BadGateway, "<html>bad gateway</html>"))
        // a success that is not a ticket
        assertEquals(SupportResult.Failed(SupportError.Server(200)), outcome(HttpStatusCode.OK, "not json"))
    }

    @Test
    fun noAnswerIsANetworkFailure() = runTest {
        val c = client { throw kotlinx.io.IOException("connection refused") }
        assertEquals(SupportResult.Failed(SupportError.Network), c.submit(ticket, emptyList(), null))
    }
}
