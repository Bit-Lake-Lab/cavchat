package com.bitlakelab.cavchat.account

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The account against the in-memory contract (FakeCloud), on virtual time. */
class AccountManagerTest {
    private val start = 1_800_000_000_000L // a fixed wall-clock origin for the virtual clock

    private inner class Rig(val test: TestScope, val store: MemoryStore = MemoryStore()) {
        val clock = { start + test.testScheduler.currentTime }
        val fake = FakeCloud(clock)
        val http = fake.httpClient(StandardTestDispatcher(test.testScheduler))
        val opened = mutableListOf<String>()
        var openWorks = true

        fun manager() = AccountManager(
            cloud = CloudApi(http, "https://api.test", "macos", "1.0.0"),
            auth = FirebaseAuthRest(http, "KEY", "https://idt.test", "https://sts.test", mapOf("X-Ios-Bundle-Identifier" to "x")),
            store = store,
            device = { DeviceInfo("inst-1", "macos", "  Test Mac  ", "Mac16,1", "macOS 27.2", "1.0.0") },
            openUrl = { opened += it; openWorks },
            scope = test.backgroundScope,
            appVersion = "1.0.0",
            now = { Instant.fromEpochMilliseconds(clock()) },
        )

        fun calls(path: String) = fake.requests.count { it.path == path }

        /** Signs in through the whole link flow; returns the manager. */
        fun signedIn(): AccountManager {
            val m = manager()
            m.startLink()
            test.runCurrent()
            val code = (m.state.value as AccountState.Linking).userCode
            fake.approve(code)
            advance(fake.interval.seconds)
            assertIs<AccountState.SignedIn>(m.state.value)
            return m
        }

        fun advance(d: Duration) {
            test.advanceTimeBy(d)
            test.runCurrent()
        }
    }

    @Test
    fun signedOutTheAppNeverCallsTheCloud() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        m.onForeground()
        rig.advance(30.minutes)
        m.onForeground()
        rig.advance(1.seconds)
        assertEquals(AccountState.SignedOut(), m.state.value)
        assertTrue(rig.fake.requests.isEmpty())
    }

    @Test
    fun theDeviceLinkSignsIn() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        m.startLink()
        assertEquals(AccountState.Starting, m.state.value)
        runCurrent()

        val linking = assertIs<AccountState.Linking>(m.state.value)
        assertEquals("https://cavchat.test/link?code=${linking.userCode}", rig.opened.single())
        assertTrue(linking.browserOpened)
        val link = rig.fake.link(linking.userCode)
        assertEquals("macos", link.client)
        assertEquals("Test Mac", link.device["name"]!!.toString().trim('"'))
        assertEquals("inst-1", link.device["installation_id"]!!.toString().trim('"'))

        // pending while nobody approves, one poll per interval
        rig.advance(3.seconds)
        rig.advance(3.seconds)
        assertEquals(2, rig.calls("/v1/link/poll"))
        assertIs<AccountState.Linking>(m.state.value)

        rig.fake.approve(linking.userCode)
        rig.advance(3.seconds)

        val signedIn = assertIs<AccountState.SignedIn>(m.state.value)
        assertEquals(AccountProfile("Ana", "ana@example.com", null), signedIn.profile)
        assertEquals("A", signedIn.profile.initial)
        assertEquals(1, rig.calls("/v1/accounts:signInWithCustomToken"))
        assertEquals("x", rig.fake.requests.first { it.path == "/v1/accounts:signInWithCustomToken" }.headers["x-ios-bundle-identifier"])
        assertEquals("KEY", rig.fake.requests.first { it.path == "/v1/accounts:signInWithCustomToken" }.query["key"])
        val stored = assertNotNull(rig.store.value)
        assertTrue(rig.fake.activeSessions().single().id in stored)

        // polling stopped
        rig.advance(1.minutes)
        assertEquals(3, rig.calls("/v1/link/poll"))

        // a new start of the app finds the account without asking anyone
        val before = rig.fake.requests.size
        val again = rig.manager()
        assertEquals(signedIn, again.state.value)
        assertEquals(before, rig.fake.requests.size)
    }

    @Test
    fun declinedExpiredAndCancelledLinksEndSignedOut() = runTest {
        val rig = Rig(this)
        val m = rig.manager()

        m.startLink(); runCurrent()
        rig.fake.deny((m.state.value as AccountState.Linking).userCode)
        rig.advance(3.seconds)
        assertEquals(AccountState.SignedOut("The sign-in was declined in the browser."), m.state.value)

        m.startLink(); runCurrent()
        rig.advance(11.minutes)
        assertEquals(AccountState.SignedOut(AccountManager.EXPIRED), m.state.value)
        m.dismissNotice()
        assertEquals(AccountState.SignedOut(), m.state.value)

        m.startLink(); runCurrent()
        assertIs<AccountState.Linking>(m.state.value)
        val polls = rig.calls("/v1/link/poll")
        m.cancelLink()
        assertEquals(AccountState.SignedOut(), m.state.value)
        rig.advance(1.minutes)
        assertEquals(polls, rig.calls("/v1/link/poll"))
        assertNull(rig.store.value)
    }

    @Test
    fun slowDownAddsFiveSecondsToTheInterval() = runTest {
        val rig = Rig(this)
        rig.fake.slowDownPolls = 1
        val m = rig.manager()
        m.startLink(); runCurrent()
        rig.advance(3.seconds) // slow_down
        rig.advance(8.seconds) // next poll 8 s later
        rig.advance(8.seconds)
        assertEquals(listOf(3_000L, 11_000L, 19_000L), rig.fake.pollTimes.map { it - start })
        assertIs<AccountState.Linking>(m.state.value)
    }

    @Test
    fun aDropOutWhilePollingIsRidden() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        m.startLink(); runCurrent()
        val code = (m.state.value as AccountState.Linking).userCode
        rig.fake.offline = true
        rig.advance(9.seconds)
        assertIs<AccountState.Linking>(m.state.value)
        rig.fake.offline = false
        rig.fake.approve(code)
        rig.advance(3.seconds)
        assertIs<AccountState.SignedIn>(m.state.value)
    }

    @Test
    fun noConnectionAtStartSaysSoAndTheBrowserNeedNotOpen() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        rig.fake.offline = true
        m.startLink(); runCurrent()
        val out = assertIs<AccountState.SignedOut>(m.state.value)
        assertTrue(out.notice!!.startsWith("Couldn't reach CavChat"))

        rig.fake.offline = false
        rig.openWorks = false
        m.startLink(); runCurrent()
        assertFalse(assertIs<AccountState.Linking>(m.state.value).browserOpened)
    }

    @Test
    fun theIdTokenIsRefreshedWhenLessThanFiveMinutesAreLeft() = runTest {
        val rig = Rig(this)
        rig.fake.idTokenLifetimeSeconds = 20 * 60
        val m = rig.signedIn()
        val firstToken = rig.store.value!!

        rig.advance(10.minutes)
        assertTrue(m.heartbeat())
        assertEquals(0, rig.fake.refreshes) // 10 minutes left: no refresh

        rig.advance(6.minutes) // 4 minutes left
        assertTrue(m.heartbeat())
        assertEquals(1, rig.fake.refreshes)
        val hb = rig.fake.requests.last { it.path == "/v1/sessions/current/heartbeat" }
        assertTrue(hb.headers["authorization"]!!.startsWith("Bearer "))
        assertFalse(firstToken.contains(hb.headers["authorization"]!!.removePrefix("Bearer ")))
        assertTrue(rig.store.value!!.contains(hb.headers["authorization"]!!.removePrefix("Bearer ")))

        // and the refreshed one is used afterwards
        assertTrue(m.heartbeat())
        assertEquals(1, rig.fake.refreshes)
    }

    @Test
    fun everyCallCarriesTheHeaders() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        assertTrue(m.heartbeat())
        val hb = rig.fake.requests.last { it.path == "/v1/sessions/current/heartbeat" }
        assertEquals(rig.fake.activeSessions().single().id, hb.headers["x-cavchat-session"])
        assertEquals("macos", hb.headers["x-cavchat-client"])
        assertEquals("1.0.0", hb.headers["x-cavchat-version"])
        assertTrue(hb.body.contains("\"app_version\":\"1.0.0\""))
        assertEquals("macos", rig.fake.requests.first { it.path == "/v1/link/start" }.headers["x-cavchat-client"])
    }

    @Test
    fun heartbeatsOnForegroundAtMostEveryTenMinutes() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        val beats = { rig.calls("/v1/sessions/current/heartbeat") }

        m.onForeground(); runCurrent()
        assertEquals(0, beats()) // the session was just opened
        rig.advance(9.minutes)
        m.onForeground(); runCurrent()
        assertEquals(0, beats())
        rig.advance(2.minutes)
        m.onForeground(); runCurrent()
        assertEquals(1, beats())
        rig.advance(1.minutes)
        m.onForeground(); runCurrent()
        assertEquals(1, beats())

        // a fresh start beats at once
        val restarted = rig.manager()
        restarted.onForeground(); runCurrent()
        assertEquals(2, beats())
        assertEquals(2, rig.fake.activeSessions().single().heartbeats)
    }

    @Test
    fun aSessionEndedOnTheWebSignsOutWithANotice() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        rig.fake.revokeSession(rig.fake.sessions.values.single().id)
        assertFalse(m.heartbeat())
        assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m.state.value)
        assertNull(rig.store.value)
        assertFalse(m.signedIn)
    }

    @Test
    fun signOutEverywhereSignsOut() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        rig.advance(1.seconds)
        rig.fake.revokeAll("u1")
        rig.advance(1.seconds)
        assertFalse(m.heartbeat())
        assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m.state.value)
        assertNull(rig.store.value)
    }

    @Test
    fun aRefreshTokenFirebaseRefusesSignsOut() = runTest {
        for (reason in listOf("INVALID_REFRESH_TOKEN", "USER_NOT_FOUND", "TOKEN_EXPIRED")) {
            val rig = Rig(this)
            rig.fake.idTokenLifetimeSeconds = 4 * 60 // always due for a refresh
            val m = rig.signedIn()
            rig.fake.refreshFailure = reason
            assertFalse(m.heartbeat(), reason)
            assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m.state.value, reason)
            assertNull(rig.store.value, reason)
        }
    }

    @Test
    fun beingOfflineChangesNothing() = runTest {
        val rig = Rig(this)
        rig.fake.idTokenLifetimeSeconds = 4 * 60
        val m = rig.signedIn()
        val stored = rig.store.value
        rig.fake.offline = true
        assertFalse(m.heartbeat())
        m.onForeground(); rig.advance(1.seconds)
        assertIs<AccountState.SignedIn>(m.state.value)
        assertEquals(stored, rig.store.value)
        // a server error is no revocation either
        rig.fake.offline = false
        rig.fake.refreshFailure = "INTERNAL"
        assertTrue(m.heartbeat()) // the current token still lasts
        assertIs<AccountState.SignedIn>(m.state.value)
    }

    @Test
    fun aTokenTheServerNoLongerTakesIsRefreshedOnce() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        rig.fake.forgetIdTokens()
        assertTrue(m.heartbeat())
        assertEquals(1, rig.fake.refreshes)
        assertIs<AccountState.SignedIn>(m.state.value)
    }

    @Test
    fun signOutWipesAtOnceAndEndsTheSession() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        val session = rig.fake.activeSessions().single()
        m.signOut()
        assertEquals(AccountState.SignedOut(), m.state.value)
        assertNull(rig.store.value)
        runCurrent()
        assertFalse(session.active)
        val delete = rig.fake.requests.single { it.method == "DELETE" }
        assertEquals(session.id, delete.headers["x-cavchat-session"])

        // offline, signing out still works locally
        val m2 = rig.signedIn()
        rig.fake.offline = true
        m2.signOut()
        runCurrent()
        assertEquals(AccountState.SignedOut(), m2.state.value)
        assertNull(rig.store.value)
    }

    @Test
    fun aDamagedStoreIsForgotten() = runTest {
        val rig = Rig(this, MemoryStore("not json"))
        val m = rig.manager()
        assertEquals(AccountState.SignedOut(), m.state.value)
        assertNull(rig.store.value)
    }

    @Test
    fun deviceObjectsStayWithinTheContract() {
        val d = DeviceInfo("i", "linux", "x".repeat(80), "m".repeat(80), "", "v".repeat(40)).clean()
        assertEquals(60, d.name.length)
        assertEquals(60, d.model!!.length)
        assertNull(d.osVersion)
        assertEquals(30, d.appVersion!!.length)
        assertEquals("linux", DeviceInfo("i", "linux", "   ").clean().name)

        val id = newInstallationId()
        assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(id), id)
    }

    @Test
    fun endpointsComeFromLaunchOptionsOnlyWhereAllowed() {
        val values = mapOf("account-api" to "http://127.0.0.1:9000", "account-firebase" to "http://127.0.0.1:9000")
        assertEquals(AccountEndpoints(), AccountEndpoints.resolve(false, values))
        val e = AccountEndpoints.resolve(true, values)
        assertEquals("http://127.0.0.1:9000", e.api)
        assertEquals("http://127.0.0.1:9000", e.identityToolkit)
        assertEquals("http://127.0.0.1:9000", e.secureToken)
        assertEquals("https://cavchat.bitlakelab.com/account", e.manageUrl)
    }
}
