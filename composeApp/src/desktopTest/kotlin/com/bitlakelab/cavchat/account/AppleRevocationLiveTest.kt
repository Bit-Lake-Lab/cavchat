package com.bitlakelab.cavchat.account

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.delete
import io.ktor.client.request.header
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The Apple token revocation request against the real Firebase project, with a throwaway user
 * that has no Apple link: Firebase takes the request (key, path, body) and answers that it finds
 * no Apple record to revoke, which is as far as a check without a real Apple ID on a device can
 * go. Runs only with `CAVCHAT_LIVE_TOKEN` (a custom token for a throwaway uid, made with the
 * project's service account); `CAVCHAT_LIVE_IOS_API_KEY` also checks the iOS app's key, sent with
 * its bundle id as the app does. The throwaway user is deleted at the end (`DELETE /v1/me`).
 */
class AppleRevocationLiveTest {
    private val token = System.getenv("CAVCHAT_LIVE_TOKEN")?.takeIf { it.isNotBlank() }
    private val iosKey = System.getenv("CAVCHAT_LIVE_IOS_API_KEY")?.takeIf { it.isNotBlank() }

    @Test
    fun firebaseTakesTheRevocationRequest() = runBlocking {
        assumeTrue("set CAVCHAT_LIVE_TOKEN to run against the real Firebase project", token != null)
        val http = HttpClient(OkHttp)
        val web = FirebaseAuthRest(http, DesktopAccountPlatform.WEB_API_KEY)
        val idToken = web.signInWithCustomToken(token!!).idToken
        try {
            val keys = listOf(web) + listOfNotNull(
                iosKey?.let { FirebaseAuthRest(http, it, extraHeaders = mapOf("X-Ios-Bundle-Identifier" to "com.bitlakelab.cavchat")) },
            )
            for (rest in keys) {
                val refused = assertFailsWith<FirebaseAuthException> { rest.revokeAppleToken(idToken, "not-a-real-apple-code") }
                // past the key, the path and the body's checks: no Apple link to revoke for this user
                assertEquals("INVALID_ACTION", refused.reason, refused.message)
                assertEquals(400, refused.status)
            }
            // the user is not linked to Apple, as Firebase says
            assertTrue(APPLE_PROVIDER !in web.lookup(idToken)?.providers.orEmpty())
        } finally {
            val status = http.delete("${AccountEndpoints.API}/v1/me") {
                header("Authorization", "Bearer $idToken")
                header("X-CavChat-Client", "macos")
                header("X-CavChat-Version", "live-test")
            }.status.value
            println("DELETE /v1/me -> $status")
            http.close()
        }
    }
}
