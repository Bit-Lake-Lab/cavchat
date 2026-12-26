package com.bitlakelab.cavchat.account

import com.bitlakelab.cavchat.fakeEngine
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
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
 * saves a picture of each state. The sidebar's account menu, signed out and in, the same way.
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
        // a menu or a dialog is a root of its own over the window's: draw them in order
        val layers = onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().indices.map {
            onAllNodes(androidx.compose.ui.test.isRoot())[it].captureToImage().toAwtImage()
        }
        val out = java.awt.image.BufferedImage(layers[0].width, layers[0].height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { layers.forEach { drawImage(it, 0, 0, null) }; dispose() }
        ImageIO.write(out, "png", File(dir, "$name.png").apply { parentFile.mkdirs() })
    }

    private data class Started(val dir: String, val firebase: CustomTokenSession, val account: AccountManager)

    /** The real app on [route], its account against the mock server. */
    private fun ComposeUiTest.start(route: Route): Started {
        val dir = Files.createTempDirectory("cavchat-account-ui").toString()
        System.setProperty("cavchat.dataDir", dir)
        val values = mapOf("account-api" to server.url, "account-web" to server.url, "account-firebase" to server.url)
        initKoin(desktopModule, LaunchOptions(route = route, values = values), fakeEngine())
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

        return Started(dir, firebase, account)
    }

    @Test
    fun signInAndOutFromSettings() = runComposeUiTest {
        val (dir, firebase, account) = start(Route.Settings)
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
        onAllNodesWithText("Ana").onFirst().assertExists()
        onAllNodesWithText("ana@example.com").onFirst().assertExists()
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

    @Test
    fun deleteTheAccountFromSettings() = runComposeUiTest {
        val (dir, firebase, account) = start(Route.Settings)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-google") }
        kotlinx.coroutines.runBlocking { firebase.signIn(server.fake { it.customToken() }) }
        account.providerSignedIn()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-delete") }

        // asking first, and Cancel leaves everything as it was
        onNodeWithTag("account-delete").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-delete-dialog") }
        onNodeWithText("Delete your CavChat account?").assertExists()
        onNodeWithText("Your conversations, models and settings stay on this device", substring = true).assertExists()
        assertTrue(!onAllNodesWithTagExists("account-delete-apple")) // a Google account: nothing about Apple
        shot("account-delete-dialog")
        onNodeWithText("Cancel").performClick()
        waitUntil(timeoutMillis = 5_000) { !onAllNodesWithTagExists("account-delete-dialog") }
        assertTrue(server.fake { it.users.containsKey("u1") })

        // confirmed: deleted in the cloud, signed out here with a notice
        onNodeWithTag("account-delete").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-delete-confirm") }
        onNodeWithTag("account-delete-confirm").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-google") }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-notice") }
        onNodeWithText(AccountManager.DELETED_NOTICE).assertExists()
        assertTrue(!onAllNodesWithTagExists("account-delete-dialog"))
        assertTrue(server.fake { !it.users.containsKey("u1") && it.activeSessions().isEmpty() })
        assertTrue(!File(dir, "account.json").exists())
        waitUntil(timeoutMillis = 10_000) { firebase.currentUser() == null }
    }

    @Test
    fun deleteAnAppleAccountOnTheDesktop() = runComposeUiTest {
        // an account made with Sign in with Apple on an iPhone, signed in here too
        server.fake { it.users["u1"] = FakeCloud.User("u1", "ana@privaterelay.appleid.com", "Ana", providers = listOf("apple.com")) }
        val (dir, firebase, account) = start(Route.Settings)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-google") }
        kotlinx.coroutines.runBlocking { firebase.signIn(server.fake { it.customToken() }) }
        account.providerSignedIn()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-delete") }

        // the desktop can't ask Apple: the dialog says where to remove CavChat from the Apple Account
        onNodeWithTag("account-delete").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-delete-dialog") }
        onNodeWithText(AccountManager.APPLE_SETTINGS_HINT).assertExists()
        shot("account-delete-apple-dialog")
        onNodeWithTag("account-delete-confirm").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-notice") }
        onNodeWithText(AccountManager.DELETED_APPLE_NOTICE).assertExists()
        shot("account-delete-apple-deleted")
        assertTrue(server.fake { f -> !f.users.containsKey("u1") && f.requests.none { it.path == "/v2/accounts:revokeToken" } })
        assertTrue(!File(dir, "account.json").exists())
    }

    @Test
    fun signInAndOutFromTheSidebarsAccountMenu() = runComposeUiTest {
        val started = start(Route.Home)
        val account = started.account

        // signed out: "Sign in" at the foot of the sidebar, and a menu with sign in and Settings
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagExists("account-row") }
        onNodeWithTag("account-row").assertExists()
        onNodeWithText("Sign in").assertExists()
        onNodeWithTag("account-row").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-menu-sign-in") }
        onNodeWithTag("account-menu-settings").assertExists()
        assertTrue(!onAllNodesWithTagExists("account-menu-sign-out"))
        shot("account-menu-signed-out")

        // sign in opens Google and Apple
        onNodeWithTag("account-menu-sign-in").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("sign-in-dialog") }
        onNodeWithTag("account-google").assertExists()
        onNodeWithTag("account-apple").assertExists()
        shot("account-sign-in-dialog")

        // the provider's part done: the dialog closes, the row shows who is signed in
        kotlinx.coroutines.runBlocking { started.firebase.signIn(server.fake { it.customToken() }) }
        account.providerSignedIn()
        waitUntil(timeoutMillis = 10_000) { !onAllNodesWithTagExists("sign-in-dialog") && onAllNodesWithText("Ana").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("avatar-initial", useUnmergedTree = true).assertExists()
        onNodeWithTag("account-row").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-menu-sign-out") }
        onNodeWithTag("account-menu-settings").assertExists()
        assertTrue(!onAllNodesWithTagExists("account-menu-sign-in"))
        shot("account-menu-signed-in")

        // sign out from the menu
        onNodeWithTag("account-menu-sign-out").performClick()
        waitUntil(timeoutMillis = 10_000) { account.state.value is AccountState.SignedOut }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Sign in").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(!File(started.dir, "account.json").exists())

        // Settings from the menu
        onNodeWithTag("account-row").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-menu-settings") }
        onNodeWithTag("account-menu-settings").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("account-google") }
    }

    private fun ComposeUiTest.onAllNodesWithTagExists(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}
