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
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.AclFileAttributeView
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
 * with the desktop's own store: the provider's sign-in (a custom token, where the app has
 * Google or Apple through KMPAuth), the session opened, heartbeat, a session ended on the web,
 * sign in again, sign out.
 */
class AccountEndToEndTest {
    private val dir = Files.createTempDirectory("cavchat-account").toFile()
    private val server = MockCloudServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = HttpClient(OkHttp) {
        install(HttpTimeout) { connectTimeoutMillis = 5_000; requestTimeoutMillis = 10_000 }
    }
    private val endpoints = AccountEndpoints.resolve(
        true,
        mapOf("account-api" to server.url, "account-web" to server.url, "account-firebase" to server.url),
    )
    private val platform = DesktopAccountPlatform(dir.path)
    private val rest = FirebaseAuthRest(http, platform.firebaseApiKey, endpoints.identityToolkit, endpoints.secureToken, platform.firebaseHeaders)
    /** Firebase as KMPAuth keeps it: it outlives a restart of the app. */
    private val firebase = CustomTokenSession(rest)

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        http.close()
        server.close()
        dir.deleteRecursively()
    }

    private fun manager(store: SecureStore): AccountManager = AccountManager(
        cloud = CloudApi(http, endpoints.api, platform.client, "9.9.9"),
        firebase = firebase,
        store = store,
        device = { platform.device("0b4f8c52-1111-4222-8333-944455556666", "9.9.9") },
        scope = scope,
        appVersion = "9.9.9",
        legacyAuth = rest,
    )

    /** The client this computer's app names itself as. */
    private val hostClient = System.getProperty("os.name").let { if (it.startsWith("Mac")) "macos" else if (it.startsWith("Windows")) "windows" else "linux" }

    /** What "Continue with Google" leaves: a Firebase user; then the app's part. */
    private suspend fun signIn(m: AccountManager): AccountState.SignedIn {
        firebase.signIn(server.fake { it.customToken() })
        m.providerSignedIn()
        return withTimeout(10.seconds) { m.state.first { it is AccountState.SignedIn } } as AccountState.SignedIn
    }

    @Test
    fun signInHeartbeatRevocationAndSignOut() = runBlocking {
        val store = OwnerOnlyFileStore(File(dir, "account.json"))
        val m = manager(store)
        assertIs<AccountState.SignedOut>(m.state.value)
        assertEquals(0, server.fake { it.requests.size })

        // sign in: the session opened with the ID token
        val signedIn = signIn(m)
        assertEquals("Ana", signedIn.profile.name)
        assertEquals("ana@example.com", signedIn.profile.email)
        val open = server.fake { f -> f.requests.single { it.path == "/v1/sessions" } }
        assertEquals(hostClient, open.headers["x-cavchat-client"])
        assertTrue(open.headers["authorization"]!!.startsWith("Bearer eyJ"))
        assertTrue("\"installation_id\":\"0b4f8c52-1111-4222-8333-944455556666\"" in open.body)
        assertTrue("\"product\":\"cavchat\"" in open.body)

        // the session is on disk, owner-only; no token there
        val file = File(dir, "account.json")
        assertTrue(file.isFile)
        assertOwnerOnly(file)
        val session = server.fake { it.activeSessions().single() }
        assertTrue(session.id in file.readText())
        assertFalse("eyJ" in file.readText())
        assertEquals(hostClient, session.client)

        // heartbeat with every header
        assertTrue(m.heartbeat())
        val hb = server.fake { f -> f.requests.last { it.path == "/v1/sessions/current/heartbeat" } }
        assertEquals(session.id, hb.headers["x-cavchat-session"])
        assertEquals("9.9.9", hb.headers["x-cavchat-version"])
        assertTrue(hb.headers["authorization"]!!.startsWith("Bearer eyJ"))
        assertEquals(DesktopAccountPlatform.WEB_API_KEY, server.fake { f -> f.requests.first { it.path == "/v1/accounts:signInWithCustomToken" }.query["key"] })

        // a restart finds the account in the store
        val restarted = manager(OwnerOnlyFileStore(file))
        assertEquals(signedIn, restarted.state.value)

        // the user ends this session on the web: the next heartbeat signs out with a notice
        server.fake { it.revokeSession(session.id) }
        assertFalse(m.heartbeat())
        assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m.state.value)
        assertFalse(file.exists())
        withTimeout(10.seconds) { while (firebase.currentUser() != null) kotlinx.coroutines.delay(20) }

        // sign in again, then sign out: the session ends on the server, Firebase signs out
        m.dismissNotice()
        signIn(m)
        val second = server.fake { it.activeSessions().single() }
        m.signOut()
        assertEquals(AccountState.SignedOut(), m.state.value)
        assertNull(store.read())
        withTimeout(10.seconds) { while (server.fake { second.active }) kotlinx.coroutines.delay(50) }
        val delete = server.fake { f -> f.requests.single { it.method == "DELETE" } }
        assertEquals(second.id, delete.headers["x-cavchat-session"])
        assertNull(firebase.currentUser())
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
        assertOwnerOnly(f)
        s.clear()
        assertNull(s.read())
    }

    /** rw for the owner alone: POSIX modes, or on Windows an ACL that names only the owner. */
    private fun assertOwnerOnly(f: File) {
        val path = f.toPath()
        if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
            assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), Files.getPosixFilePermissions(path))
        } else {
            val acl = Files.getFileAttributeView(path, AclFileAttributeView::class.java).acl
            assertEquals(listOf(Files.getOwner(path)), acl.map { it.principal() })
        }
    }
}
