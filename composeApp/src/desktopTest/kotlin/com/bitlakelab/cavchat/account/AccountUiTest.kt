package com.bitlakelab.cavchat.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.ExperimentalTestApi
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
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.EngineMode
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Settings → Account in the real app shell, against [MockCloudServer]: the Google and Apple
 * buttons, a failed sign-in's notice, signed in (the provider's part done with a custom token,
 * as KMPAuth would leave it), sign out. With `CAVCHAT_SHOTS=DIR` in the environment it also
 * saves a picture of each state.
 */
@OptIn(ExperimentalTestApi::class)
class AccountUiTest {
    private val server = MockCloudServer()
    private val opened = mutableListOf<String>()

    @AfterTest
    fun tearDown() {
        stopKoin()
        server.close()
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = (System.getProperty("cavchat.shots") ?: System.getenv("CAVCHAT_SHOTS"))?.takeIf { it.isNotBlank() } ?: return
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    @Test
    fun signInAndOutFromSettings() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-account-ui").toString()
        System.setProperty("cavchat.dataDir", dir)
        File(dir, "settings.json").writeText("""{"engineMode":"Demo"}""")
        val values = mapOf("account-api" to server.url, "account-web" to server.url, "account-firebase" to server.url)
        initKoin(desktopModule, LaunchOptions(route = Route.Settings, engine = EngineMode.Demo, values = values))
        val koin = KoinPlatform.getKoin()
        val endpoints = koin.get<AccountEndpoints>()
        val http = koin.get<io.ktor.client.HttpClient>()
        val platform = koin.get<AccountPlatform>()
        // Firebase as KMPAuth leaves it after Google or Apple, without a browser
        val firebase = RestFirebaseSession(
            FirebaseAuthRest(http, platform.firebaseApiKey, endpoints.identityToolkit, endpoints.secureToken, platform.firebaseHeaders),
        )
        val account = AccountManager(
            cloud = CloudApi(http, endpoints.api, platform.client, "9.9.9"),
            firebase = firebase,
            store = platform.secureStore,
            device = { platform.device("ui-test", "9.9.9") },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            appVersion = "9.9.9",
        )
        koin.loadModules(
            listOf(
                module {
                    single { account }
                    // the "browser": remember the address instead of opening one
                    single<PlatformActions> { object : PlatformActions { override fun openUrl(url: String) = opened.add(url) } }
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

        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-google") }
        onNodeWithText("Optional. Your conversations never leave this device.", substring = true).assertExists()
        onNodeWithText("Continue with Google").assertExists()
        onNodeWithText("Continue with Apple").assertExists()
        onNodeWithTag("account-apple").assertExists()
        shot("account-signed-out")
        assertEquals(0, server.fake { it.requests.size }) // signed out: no call at all

        // a provider's failure shows why
        account.providerFailed(signInFailureNotice(SignInProvider.Apple, IllegalStateException("invalid_client")))
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-notice") }
        onNodeWithText("Signing in with Apple didn't work (invalid_client). Try again, or continue with Google.").assertExists()
        shot("account-apple-failed")

        // the provider's part done: the app opens its session
        kotlinx.coroutines.runBlocking { firebase.signIn(server.fake { it.customToken() }) }
        account.providerSignedIn()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-sign-out") }
        onNodeWithText("Ana").assertExists()
        onNodeWithText("ana@example.com").assertExists()
        onNodeWithText("Manage devices and sessions").assertExists()
        shot("account-signed-in")
        assertTrue(File(dir, "account.json").isFile)
        assertEquals(1, server.fake { it.activeSessions().size })

        onNodeWithText("Manage devices and sessions").performClick()
        assertEquals("${server.url}/account", opened.last())

        onNodeWithTag("account-sign-out").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-google") }
        assertTrue(!File(dir, "account.json").exists())
        waitUntil(timeoutMillis = 10_000) { server.fake { it.activeSessions().isEmpty() } }
        waitUntil(timeoutMillis = 10_000) { firebase.currentUser() == null }
    }

    private fun ComposeUiTest.onAllNodesWithTagExists(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
}
