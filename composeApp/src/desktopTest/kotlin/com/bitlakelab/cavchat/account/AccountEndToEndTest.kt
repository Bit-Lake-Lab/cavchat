package com.bitlakelab.cavchat.account

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The whole account flow over real HTTP (OkHttp, as the desktop app) against [MockCloudServer],
 * with the desktop's own store: sign in through the link and the "browser" (the mock's approval
 * page), heartbeat, a session ended on the web, sign in again, sign out.
 */
class AccountEndToEndTest {
    private val dir = Files.createTempDirectory("cavchat-account").toFile()
    private val server = MockCloudServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = HttpClient(OkHttp) {
        install(HttpTimeout) { connectTimeoutMillis = 5_000; requestTimeoutMillis = 10_000 }
    }

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        http.close()
        server.close()
        dir.deleteRecursively()
    }

    private fun manager(store: SecureStore, opened: MutableList<String>): AccountManager {
        val endpoints = AccountEndpoints.resolve(
            true,
            mapOf("account-api" to server.url, "account-web" to server.url, "account-firebase" to server.url),
        )
        val platform = DesktopAccountPlatform(dir.path)
        return AccountManager(
            cloud = CloudApi(http, endpoints.api, platform.client, "9.9.9"),
            auth = FirebaseAuthRest(http, platform.firebaseApiKey, endpoints.identityToolkit, endpoints.secureToken, platform.firebaseHeaders),
            store = store,
            device = { platform.device("0b4f8c52-1111-4222-8333-944455556666", "9.9.9") },
            openUrl = { opened += it; true },
            scope = scope,
            appVersion = "9.9.9",
        )
    }

    /** What the user does in the browser: open the page, press Approve. */
    private fun approveInBrowser(url: String) {
        val code = url.substringAfter("code=")
        val page = java.net.URI(url).toURL().readText()
        assertTrue("Approve" in page, page)
        val c = java.net.URI("${server.url}/link").toURL().openConnection() as java.net.HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.outputStream.use { it.write("code=$code&action=approve".toByteArray()) }
        assertTrue("Approved" in c.inputStream.readBytes().decodeToString())
    }

    @Test
    fun signInHeartbeatRevocationAndSignOut() = runBlocking {
        server.fake { it.interval = 1 }
        val store = OwnerOnlyFileStore(File(dir, "account.json"))
        val opened = mutableListOf<String>()
        val m = manager(store, opened)
        assertIs<AccountState.SignedOut>(m.state.value)
        assertEquals(0, server.fake { it.requests.size })

        // sign in
        m.startLink()
        val linking = withTimeout(10.seconds) { m.state.first { it is AccountState.Linking } } as AccountState.Linking
        assertEquals("${server.url}/link?code=${linking.userCode}", opened.single())
        val start = server.fake { f -> f.requests.single { it.path == "/v1/link/start" } }
        assertEquals("macos", start.headers["x-cavchat-client"]) // this suite runs on macOS
        assertTrue("\"installation_id\":\"0b4f8c52-1111-4222-8333-944455556666\"" in start.body)
        approveInBrowser(opened.single())
        val signedIn = withTimeout(10.seconds) { m.state.first { it is AccountState.SignedIn } } as AccountState.SignedIn
        assertEquals("Ana", signedIn.profile.name)
        assertEquals("ana@example.com", signedIn.profile.email)

        // the tokens are on disk, owner-only
        val file = File(dir, "account.json")
        assertTrue(file.isFile)
        assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), Files.getPosixFilePermissions(file.toPath()))
        val session = server.fake { it.activeSessions().single() }
        assertTrue(session.id in file.readText())
        assertEquals("macos", session.client)

        // heartbeat with every header
        assertTrue(m.heartbeat())
        val hb = server.fake { f -> f.requests.last { it.path == "/v1/sessions/current/heartbeat" } }
        assertEquals(session.id, hb.headers["x-cavchat-session"])
        assertEquals("9.9.9", hb.headers["x-cavchat-version"])
        assertTrue(hb.headers["authorization"]!!.startsWith("Bearer eyJ"))
        assertEquals(DesktopAccountPlatform.WEB_API_KEY, server.fake { f -> f.requests.first { it.path == "/v1/accounts:signInWithCustomToken" }.query["key"] })

        // a restart finds the account in the store
        val restarted = manager(OwnerOnlyFileStore(file), mutableListOf())
        assertEquals(signedIn, restarted.state.value)

        // the user ends this session on the web: the next heartbeat signs out with a notice
        server.fake { it.revokeSession(session.id) }
        assertFalse(m.heartbeat())
        assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m.state.value)
        assertFalse(file.exists())

        // sign in again, then sign out: the session ends on the server too
        m.dismissNotice()
        opened.clear()
        m.startLink()
        withTimeout(10.seconds) { m.state.first { it is AccountState.Linking } }
        approveInBrowser(opened.single())
        withTimeout(10.seconds) { m.state.first { it is AccountState.SignedIn } }
        val second = server.fake { it.activeSessions().single() }
        m.signOut()
        assertEquals(AccountState.SignedOut(), m.state.value)
        assertNull(store.read())
        withTimeout(10.seconds) { while (server.fake { second.active }) kotlinx.coroutines.delay(50) }
        val delete = server.fake { f -> f.requests.single { it.method == "DELETE" } }
        assertEquals(second.id, delete.headers["x-cavchat-session"])
    }

    @Test
    fun theDesktopDeviceDescribesThisComputer() {
        val d = DesktopAccountPlatform(dir.path).device("id", "1.0").clean()
        assertTrue(d.name.isNotBlank())
        assertEquals(System.getProperty("os.name").let { if (it.startsWith("Mac")) "macos" else if (it.startsWith("Windows")) "windows" else "linux" }, d.platform)
        assertNotNull(d.osVersion)
    }

    @Test
    fun theStoreIsOwnerOnlyAndRewritesInPlace() {
        val f = File(dir, "sub/account.json")
        val s = OwnerOnlyFileStore(f)
        assertNull(s.read())
        s.write("one")
        s.write("two")
        assertEquals("two", s.read())
        assertEquals(listOf("account.json"), f.parentFile.list()!!.toList())
        assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), Files.getPosixFilePermissions(f.toPath()))
        s.clear()
        assertNull(s.read())
    }
}
