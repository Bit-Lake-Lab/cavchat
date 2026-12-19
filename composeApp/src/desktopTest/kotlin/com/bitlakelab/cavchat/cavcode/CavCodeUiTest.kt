package com.bitlakelab.cavchat.cavcode

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import com.bitlakelab.cavchat.account.AccountEndpoints
import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountPlatform
import com.bitlakelab.cavchat.account.CloudApi
import com.bitlakelab.cavchat.account.CustomTokenSession
import com.bitlakelab.cavchat.account.FirebaseAuthRest
import com.bitlakelab.cavchat.account.MockCloudServer
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.EngineMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The CavCode screens in the real app shell: signed out, signed in (against [MockCloudServer]), the computers,
 * one computer's sessions, a session with a turn that asks for permission and asks a question,
 * against [FakeCavCodeHost] through [InMemoryRelay]. With `CAVCHAT_SHOTS=DIR` it also saves a
 * picture of each step.
 */
@OptIn(ExperimentalTestApi::class)
class CavCodeUiTest {
    private val server = MockCloudServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() {
        stopKoin()
        server.close()
        scope.cancel()
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = (System.getProperty("cavchat.shots") ?: System.getenv("CAVCHAT_SHOTS"))?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        // a dialog is a second root: take the top one
        val image = onAllNodes(isRoot()).onLast().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    private fun ComposeUiTest.exists(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.textExists(text: String) = onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun signInPickAComputerAndWorkInASession() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-cavcode-ui").toString()
        System.setProperty("cavchat.dataDir", dir)
        File(dir, "settings.json").writeText("""{"engineMode":"Demo"}""")
        val values = mapOf("account-api" to server.url, "account-web" to server.url, "account-firebase" to server.url)
        initKoin(desktopModule, LaunchOptions(route = Route.CavCode, engine = EngineMode.Demo, values = values))

        val keys = runBlocking { RemoteCrypto.generateKeyPair() }
        val host = FakeCavCodeHost(scope)
        val relay = InMemoryRelay(host, keys)
        val listing = RemoteHost(
            "rh_1", name = "Ana's MacBook Pro", project = "cavchat", deviceId = "dev_1", deviceName = "Ana's MacBook Pro",
            platform = "macos", appVersion = "0.1.0", connectedAt = "2026-12-18T09:00:00Z", publicKey = B64Url.encode(keys.publicKey),
        )
        var listed = emptyList<RemoteHost>()
        val koin = KoinPlatform.getKoin()
        val endpoints = koin.get<AccountEndpoints>()
        val http = koin.get<io.ktor.client.HttpClient>()
        val platform = koin.get<AccountPlatform>()
        // Firebase as KMPAuth leaves it after Google or Apple, without a browser
        val firebase = CustomTokenSession(
            FirebaseAuthRest(http, platform.firebaseApiKey, endpoints.identityToolkit, endpoints.secureToken, platform.firebaseHeaders),
        )
        val account = AccountManager(
            cloud = CloudApi(http, endpoints.api, platform.client, "9.9.9"),
            firebase = firebase,
            store = platform.secureStore,
            device = { platform.device("ui-test", "9.9.9") },
            scope = scope,
            appVersion = "9.9.9",
        )
        koin.loadModules(
            listOf(
                module {
                    single { account }
                    single<PlatformActions> { object : PlatformActions { override fun openUrl(url: String) = true } }
                    single { CavCodeRemote(account, { account.authorizedOrThrow { listed } }, relay, scope, pauseInBackground = false) }
                },
            ),
            allowOverride = true,
        )
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }

        // signed out: what CavCode remote is, and the Google and Apple buttons
        waitUntil(timeoutMillis = 10_000) { exists("cavcode-sign-in") && exists("account-google") }
        onNodeWithText("Continue with Google").assertExists()
        onNodeWithText("Continue with Apple").assertExists()
        shot("cavcode-signed-out")
        // the provider's part done (Google or Apple): the app opens its session
        runBlocking { firebase.signIn(server.fake { it.customToken() }) }
        account.providerSignedIn()

        // no computer yet: how to turn remote on
        waitUntil(timeoutMillis = 10_000) { exists("cavcode-empty") }
        onNodeWithText("cavcode remote on", substring = true).assertExists()
        shot("cavcode-no-computers")

        listed = listOf(listing)
        onNodeWithTag("cavcode-refresh").performClick()
        waitUntil(timeoutMillis = 10_000) { exists("cavcode-host") }
        onNodeWithText("macOS · CavCode 0.1.0").assertExists()
        shot("cavcode-computers")

        onNodeWithTag("cavcode-host-details").performClick()
        val fingerprint = runBlocking { RemoteCrypto.fingerprint(keys.publicKey) }
        waitUntil(timeoutMillis = 5_000) { textExists(fingerprint) }
        shot("cavcode-host-details")
        onNodeWithText("Close").performClick()

        // the computer: its projects and sessions
        onNodeWithTag("cavcode-host").performClick()
        waitUntil(timeoutMillis = 10_000) { textExists("Fix the login redirect") }
        onNodeWithText("Connected · CavCode 0.1.0").assertExists()
        onNode(hasContentDescription("New session")).assertExists()
        shot("cavcode-host")

        // a session with history
        onNodeWithText("Fix the login redirect").performClick()
        waitUntil(timeoutMillis = 10_000) { exists("cavcode-tool") && textExists("ignores the") }
        // the whole history fits one page: nothing earlier to offer
        assertTrue(!textExists("Show earlier messages"))
        shot("cavcode-session-history")

        // a new turn: permission, then a question
        onNodeWithTag("chat-input").performTextInput("Pass the next parameter through. Ask me which approach?")
        onNodeWithTag("send").performClick()
        waitUntil(timeoutMillis = 10_000) { exists("cavcode-permission") }
        onNodeWithText("CavCode wants to run a command").assertExists()
        shot("cavcode-permission")
        onNodeWithTag("cavcode-allow-once").performClick()
        waitUntil(timeoutMillis = 10_000) { exists("cavcode-question") }
        shot("cavcode-question")
        onNodeWithText("Keep the session").performClick()
        onNodeWithTag("cavcode-answer-send").performClick()
        waitUntil(timeoutMillis = 10_000) { textExists("Only same-site paths are followed") && !exists("stop") }
        assertTrue(!exists("cavcode-permission") && !exists("cavcode-question"))
        shot("cavcode-session-done")
        assertTrue(host.requests.any { it.startsWith("POST /api/session/ses_0001fixlogin/permission/") })
    }
}
