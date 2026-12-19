package com.bitlakelab.cavchat.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.App
import com.bitlakelab.cavchat.LaunchOptions
import com.bitlakelab.cavchat.Route
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.EngineMode
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The account in the real app shell against the real CavChat Cloud and Firebase, with a
 * throwaway user: what happens after "Continue with Google" (the provider's part is a custom
 * token here), the session on the server, a revocation from the web, sign out, and the user
 * deleted at the end. Runs only with `CAVCHAT_LIVE_TOKEN` (a custom token for a throwaway uid,
 * made with the project's service account); `CAVCHAT_SHOTS=DIR` saves pictures.
 */
@OptIn(ExperimentalTestApi::class)
class AccountLiveTest {
    private val token = System.getenv("CAVCHAT_LIVE_TOKEN")?.takeIf { it.isNotBlank() }

    @AfterTest
    fun tearDown() {
        if (token != null) stopKoin()
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("CAVCHAT_SHOTS")?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    /** The web's side: its own Firebase sign-in and session. */
    private class Web(val http: HttpClient, val api: String, val firebase: RestFirebaseSession) {
        var session: String? = null

        suspend fun call(method: HttpMethod, path: String, body: String? = null): Pair<Int, String> {
            val r = http.request(api + path) {
                this.method = method
                header("Authorization", "Bearer ${firebase.idToken()}")
                header("X-CavChat-Client", "web")
                header("X-CavChat-Version", "live-test")
                session?.let { header("X-CavChat-Session", it) }
                body?.let { setBody(TextContent(it, ContentType.Application.Json)) }
            }
            return r.status.value to r.bodyAsText()
        }

        suspend fun sessions(): List<JsonObject> =
            AccountJson.parseToJsonElement(call(HttpMethod.Get, "/v1/sessions?include_ended=true").second)
                .jsonObject.getValue("sessions").jsonArray.map { it.jsonObject }
    }

    @Test
    fun signedInRevokedAndSignedOutAgainstTheRealCloud() = runComposeUiTest {
        assumeTrue("set CAVCHAT_LIVE_TOKEN to run against the real cloud", token != null)
        val dir = Files.createTempDirectory("cavchat-account-live").toString()
        System.setProperty("cavchat.dataDir", dir)
        File(dir, "settings.json").writeText("""{"engineMode":"Demo"}""")
        initKoin(desktopModule, LaunchOptions(route = Route.Settings, engine = EngineMode.Demo))
        val koin = KoinPlatform.getKoin()
        val endpoints = koin.get<AccountEndpoints>()
        val http = koin.get<HttpClient>()
        val platform = koin.get<AccountPlatform>()
        val rest = FirebaseAuthRest(http, platform.firebaseApiKey, endpoints.identityToolkit, endpoints.secureToken)
        val firebase = RestFirebaseSession(rest)
        val account = AccountManager(
            cloud = CloudApi(http, endpoints.api, platform.client, "0.0.0-live"),
            firebase = firebase,
            store = platform.secureStore,
            device = { platform.device("live-${System.currentTimeMillis()}", "0.0.0-live") },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            appVersion = "0.0.0-live",
        )
        koin.loadModules(listOf(module { single { account } }), allowOverride = true)
        val web = Web(http, endpoints.api, RestFirebaseSession(rest))
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        try {
            waitUntil(timeoutMillis = 10_000) { exists("account-google") }
            shot("live-signed-out")

            // the provider's part, then the app opens its session with the ID token
            runBlocking { firebase.signIn(token!!) }
            account.providerSignedIn()
            waitUntil(timeoutMillis = 20_000) { exists("account-sign-out") }
            onNodeWithText("Manage devices and sessions").assertExists()
            shot("live-signed-in")
            assertTrue(runBlocking { account.heartbeat() })

            // the web sees it, and ends it
            runBlocking {
                web.firebase.signIn(token!!)
                val (status, body) = web.call(
                    HttpMethod.Post, "/v1/sessions",
                    """{"client":"web","device":{"installation_id":"live-web-${System.currentTimeMillis()}","platform":"web","name":"Live test browser"}}""",
                )
                assertEquals(201, status, body)
                web.session = AccountJson.parseToJsonElement(body).jsonObject.getValue("session").jsonObject.getValue("id").jsonPrimitive.content
            }
            val app = runBlocking { web.sessions() }.single { it["client"]!!.jsonPrimitive.content == platform.client && it["active"]!!.jsonPrimitive.content == "true" }
            assertEquals("cavchat", app["product"]!!.jsonPrimitive.content)
            val appSession = app["id"]!!.jsonPrimitive.content
            assertEquals(204, runBlocking { web.call(HttpMethod.Delete, "/v1/sessions/$appSession") }.first)
            runBlocking { account.heartbeat() }
            waitUntil(timeoutMillis = 10_000) { exists("account-notice") }
            assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), account.state.value)
            shot("live-revoked")

            // sign in again, then "Sign out": the session ends as signed_out, Firebase signs out
            runBlocking { firebase.signIn(token!!) }
            account.providerSignedIn()
            waitUntil(timeoutMillis = 20_000) { exists("account-sign-out") }
            val second = runBlocking { web.sessions() }.first { it["client"]!!.jsonPrimitive.content == platform.client && it["active"]!!.jsonPrimitive.content == "true" }
            onNodeWithTag("account-sign-out").performClick()
            waitUntil(timeoutMillis = 10_000) { exists("account-google") }
            waitUntil(timeoutMillis = 20_000) {
                runBlocking { web.sessions() }.single { it["id"] == second["id"] }["end_reason"]?.jsonPrimitive?.content == "signed_out"
            }
            assertNull(firebase.currentUser())
            assertTrue(!File(dir, "account.json").exists())
        } finally {
            // the throwaway user goes: sessions, devices and the Firebase user
            runBlocking {
                if (web.firebase.currentUser() == null) web.firebase.signIn(token!!)
                web.session = null
                println("DELETE /v1/me -> ${web.call(HttpMethod.Delete, "/v1/me").first}")
            }
        }
    }

    private fun ComposeUiTest.exists(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
}
