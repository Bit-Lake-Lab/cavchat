package com.bitlakelab.cavchat.account

import com.mmk.kmpauth.core.auth.KMPAuthNetworkException
import com.mmk.kmpauth.core.auth.KMPAuthUser
import com.mmk.kmpauth.core.auth.KMPAuthUserCancelledException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
        val rest = FirebaseAuthRest(http, "KEY", "https://idt.test", "https://sts.test", mapOf("X-Ios-Bundle-Identifier" to "x"))
        /** Firebase as KMPAuth leaves it after Google or Apple. */
        val firebase = CustomTokenSession(rest, clock)
        val cloud = CloudApi(http, "https://api.test", "macos", "1.0.0")

        fun manager() = AccountManager(
            cloud = cloud,
            firebase = firebase,
            store = store,
            device = { DeviceInfo("inst-1", "macos", "  Test Mac  ", "Mac16,1", "macOS 27.2", "1.0.0") },
            scope = test.backgroundScope,
            appVersion = "1.0.0",
            now = { Instant.fromEpochMilliseconds(clock()) },
            legacyAuth = rest,
            appleRevocation = rest,
        )

        /** Makes u1 an account made with Sign in with Apple. */
        fun appleUser() {
            fake.users["u1"] = FakeCloud.User("u1", "ana@privaterelay.appleid.com", "Ana", providers = listOf("apple.com"))
        }

        fun calls(path: String) = fake.requests.count { it.path == path }

        /** What the Google or Apple button does: the provider's sign-in, then the manager. */
        suspend fun providerSignIn(m: AccountManager, uid: String = "u1") {
            firebase.signIn(fake.customToken(uid))
            m.providerSignedIn()
        }

        /** Signs in all the way; returns the manager. */
        suspend fun signedIn(): AccountManager {
            val m = manager()
            providerSignIn(m)
            test.runCurrent()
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
    fun aTestTokenSignInShowsFinishingUntilTheSessionIsOpen() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        m.signInWith { rig.firebase.signIn(rig.fake.customToken("u1")) }
        assertEquals(AccountState.Finishing, m.state.value)
        runCurrent()
        assertIs<AccountState.SignedIn>(m.state.value)
        assertEquals(1, rig.fake.activeSessions().size)

        // a token Firebase refuses: signed out, nothing opened
        val other = Rig(this)
        val n = other.manager()
        n.signInWith { other.firebase.signIn("not-a-token") }
        runCurrent()
        assertEquals(AccountState.SignedOut(AccountManager.NOT_FINISHED), n.state.value)
        assertEquals(0, other.calls("/v1/sessions"))
    }

    @Test
    fun aProviderSignInOpensThisDevicesSession() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        rig.providerSignIn(m)
        assertEquals(AccountState.Finishing, m.state.value)
        runCurrent()

        val signedIn = assertIs<AccountState.SignedIn>(m.state.value)
        assertEquals(AccountProfile("Ana", "ana@example.com", null), signedIn.profile)
        assertEquals("A", signedIn.profile.initial)
        assertTrue(m.signedIn)

        // POST /v1/sessions with the ID token, as the web does
        val open = rig.fake.requests.single { it.path == "/v1/sessions" }
        assertEquals("POST", open.method)
        assertTrue(open.headers["authorization"]!!.startsWith("Bearer eyJ"))
        assertNull(open.headers["x-cavchat-session"])
        assertEquals("macos", open.headers["x-cavchat-client"])
        assertEquals("1.0.0", open.headers["x-cavchat-version"])
        assertTrue("\"client\":\"macos\"" in open.body, open.body)
        assertTrue("\"product\":\"cavchat\"" in open.body, open.body)
        val session = rig.fake.activeSessions().single()
        assertEquals("Test Mac", session.deviceName)
        assertEquals("inst-1", session.device["installation_id"]!!.toString().trim('"'))
        assertEquals("macos", session.client)

        // kept: the session and who it is, no Firebase token (those are KMPAuth's)
        val stored = assertNotNull(rig.store.value)
        assertTrue(session.id in stored)
        assertTrue(session.deviceId in stored)
        assertFalse("eyJ" in stored)
        assertFalse("refresh_" in stored)

        // a new start of the app finds the account without asking anyone
        val before = rig.fake.requests.size
        val again = rig.manager()
        assertEquals(signedIn, again.state.value)
        assertEquals(before, rig.fake.requests.size)
    }

    @Test
    fun aFailedOrCancelledProviderSignInStaysSignedOut() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        m.providerFailed(null)
        assertEquals(AccountState.SignedOut(), m.state.value)
        m.providerFailed("Couldn't reach Google.")
        assertEquals(AccountState.SignedOut("Couldn't reach Google."), m.state.value)
        m.dismissNotice()
        assertEquals(AccountState.SignedOut(), m.state.value)
        // "signed in" with no Firebase user: nothing to open a session with
        m.providerSignedIn()
        assertEquals(AccountState.SignedOut(AccountManager.NOT_FINISHED), m.state.value)
        assertTrue(rig.fake.requests.isEmpty())
    }

    @Test
    fun aSessionThatCannotOpenSignsOutOfFirebase() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        rig.firebase.signIn(rig.fake.customToken())
        rig.fake.offline = true
        m.providerSignedIn(); runCurrent()
        val out = assertIs<AccountState.SignedOut>(m.state.value)
        assertTrue(out.notice!!.startsWith("Couldn't reach CavChat"), out.notice)
        assertNull(rig.firebase.currentUser())
        assertNull(rig.store.value)

        // the API refuses the token (the user was deleted meanwhile)
        rig.fake.offline = false
        rig.firebase.signIn(rig.fake.customToken())
        rig.fake.deleteUser("u1")
        m.providerSignedIn(); runCurrent()
        assertEquals(AccountState.SignedOut("CavChat couldn't confirm your sign-in. Try again."), m.state.value)
        assertNull(rig.firebase.currentUser())
        assertTrue(rig.fake.activeSessions().isEmpty())
    }

    @Test
    fun cancellingWhileTheSessionOpensSignsOut() = runTest {
        val rig = Rig(this)
        val m = rig.manager()
        rig.providerSignIn(m)
        assertEquals(AccountState.Finishing, m.state.value)
        m.cancelSignIn()
        runCurrent()
        assertEquals(AccountState.SignedOut(), m.state.value)
        assertNull(rig.store.value)
        assertNull(rig.firebase.currentUser())
        assertFalse(m.signedIn)
    }

    @Test
    fun anEarlierVersionsDeviceLinkSignInIsEnded() = runTest {
        for (expired in listOf(false, true)) {
            val rig = Rig(this)
            // what the device link left: its own Firebase tokens and a session
            val t = rig.rest.signInWithCustomToken(rig.fake.customToken())
            val opened = rig.cloud.openSession(t.idToken, DeviceInfo("inst-1", "macos", "Mac"))
            val expiresAt = if (expired) start - 1 else start + 3_600_000
            rig.store.value = """{"uid":"u1","idToken":"${t.idToken}","refreshToken":"${t.refreshToken}",""" +
                """"idTokenExpiresAt":$expiresAt,"sessionId":"${opened.session.id}","email":"ana@example.com"}"""
            val refreshes = rig.fake.refreshes

            val m = rig.manager()
            assertEquals(AccountState.SignedOut(AccountManager.UPGRADED_NOTICE), m.state.value, "expired=$expired")
            assertNull(rig.store.value)
            runCurrent()
            assertTrue(rig.fake.activeSessions().isEmpty(), "expired=$expired")
            assertEquals(opened.session.id, rig.fake.requests.single { it.method == "DELETE" }.headers["x-cavchat-session"])
            assertEquals(if (expired) refreshes + 1 else refreshes, rig.fake.refreshes)
        }
    }

    @Test
    fun firebaseAndTheAccountAgreeAtStart() = runTest {
        // a Firebase user with no account here (a reinstall kept it): signed out of Firebase
        val rig = Rig(this)
        rig.firebase.signIn(rig.fake.customToken())
        val m = rig.manager()
        runCurrent()
        assertEquals(AccountState.SignedOut(), m.state.value)
        assertNull(rig.firebase.currentUser())

        // an account whose Firebase user is gone (its data cleared): signed out with a notice
        val rig2 = Rig(this)
        rig2.signedIn()
        rig2.firebase.signOut()
        val m2 = rig2.manager()
        assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m2.state.value)
        assertNull(rig2.store.value)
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
    fun deletingTheAccountDeletesItInTheCloudThenSignsOutHere() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        val session = rig.fake.activeSessions().single()
        assertNull(m.deleteAccount())
        val delete = rig.fake.requests.single { it.method == "DELETE" && it.path == "/v1/me" }
        assertEquals(session.id, delete.headers["x-cavchat-session"])
        assertTrue(delete.headers["authorization"]!!.startsWith("Bearer "))
        assertNull(rig.fake.users["u1"])
        assertFalse(session.active)
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_NOTICE), m.state.value)
        assertFalse(m.signedIn)
        assertNull(rig.store.value)
        runCurrent()
        // signed out: nothing more reaches the cloud
        val before = rig.fake.requests.size
        m.onForeground(); rig.advance(30.minutes)
        assertEquals(before, rig.fake.requests.size)
    }

    @Test
    fun aFailedDeletionKeepsTheAccountAndSaysWhy() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        val stored = rig.store.value
        rig.fake.offline = true
        assertEquals(DeleteRefusal("Couldn't reach CavChat. Check your connection and try again."), m.deleteAccount())
        assertIs<AccountState.SignedIn>(m.state.value)
        assertEquals(stored, rig.store.value)
        // back online, trying again deletes it
        rig.fake.offline = false
        assertNull(m.deleteAccount())
        assertNull(rig.fake.users["u1"])
    }

    @Test
    fun deletingAnAccountAlreadySignedOutElsewhereSaysSo() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn()
        rig.fake.revokeSession(rig.fake.sessions.values.single().id)
        assertEquals(DeleteRefusal(AccountManager.DELETE_SIGNED_OUT), m.deleteAccount())
        assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m.state.value)
        assertTrue(rig.fake.users.containsKey("u1"))
        // with no account, there is nothing to delete
        assertNull(m.deleteAccount())
    }

    // ---- Sign in with Apple: revoking the Apple tokens when the account is deleted -------------

    /** Apple's sheet: a new authorization code each time, or [failure]. */
    private class FakeApple(var failure: Exception? = null, val onAsk: () -> Unit = {}) : AppleConfirmation {
        var asked = 0
        override suspend fun authorizationCode(): String {
            asked++
            onAsk()
            failure?.let { throw it }
            return "apple-code-$asked"
        }
    }

    private val revokePath = "/v2/accounts:revokeToken"

    @Test
    fun deletingAnAppleAccountRevokesItsAppleTokensFirst() = runTest {
        val rig = Rig(this)
        rig.appleUser()
        val m = rig.signedIn()
        assertTrue(m.signsInWithApple)
        val apple = FakeApple()
        assertNull(m.deleteAccount(apple))
        assertEquals(1, apple.asked)
        assertEquals(listOf("u1" to "apple-code-1"), rig.fake.revokedAppleCodes)

        // revoked while the user still existed, then deleted
        val revoke = rig.fake.requests.indexOfFirst { it.path == revokePath }
        val delete = rig.fake.requests.indexOfFirst { it.method == "DELETE" && it.path == "/v1/me" }
        assertTrue(revoke in 0 until delete, "revoke at $revoke, delete at $delete")

        // the request Firebase's iOS SDK makes: Identity Platform v2, the app's key and bundle id
        val r = rig.fake.requests[revoke]
        assertEquals("POST", r.method)
        assertEquals("KEY", r.query["key"])
        assertEquals("x", r.headers["x-ios-bundle-identifier"])
        assertTrue(r.headers["content-type"]!!.startsWith("application/json"))
        val body = AccountJson.parseToJsonElement(r.body).jsonObject
        assertEquals(setOf("idToken", "providerId", "tokenType", "token"), body.keys)
        assertEquals("apple.com", body["providerId"]!!.jsonPrimitive.content)
        assertEquals("CODE", body["tokenType"]!!.jsonPrimitive.content)
        assertEquals("apple-code-1", body["token"]!!.jsonPrimitive.content)
        assertEquals(rig.fake.requests[delete].headers["authorization"]!!.removePrefix("Bearer "), body["idToken"]!!.jsonPrimitive.content)

        assertNull(rig.fake.users["u1"])
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_NOTICE), m.state.value)
        assertNull(rig.store.value)
    }

    @Test
    fun withoutAppleNothingIsAskedOrRevoked() = runTest {
        val rig = Rig(this)
        val m = rig.signedIn() // Google
        assertFalse(m.signsInWithApple)
        val apple = FakeApple()
        assertNull(m.deleteAccount(apple))
        assertEquals(0, apple.asked)
        assertEquals(0, rig.calls(revokePath))
        assertNull(rig.fake.users["u1"])
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_NOTICE), m.state.value)
        // signed out, nothing is linked to anything
        assertFalse(m.signsInWithApple)
    }

    @Test
    fun closingApplesSheetDeletesNothing() = runTest {
        val rig = Rig(this)
        rig.appleUser()
        val m = rig.signedIn()
        val stored = rig.store.value
        val apple = FakeApple(KMPAuthUserCancelledException("The user cancelled the sign-in flow."))
        assertEquals(DeleteRefusal(AccountManager.APPLE_CANCELLED, atApple = true), m.deleteAccount(apple))
        assertEquals(0, rig.calls(revokePath))
        assertEquals(0, rig.calls("/v1/me"))
        assertIs<AccountState.SignedIn>(m.state.value)
        assertEquals(stored, rig.store.value)
        assertTrue(rig.fake.users.containsKey("u1"))

        // no connection to Apple: nothing deleted either, with its own message
        apple.failure = KMPAuthNetworkException("Apple sign-in failed because of a network problem")
        assertEquals(DeleteRefusal(AccountManager.APPLE_UNREACHABLE, atApple = true), m.deleteAccount(apple))
        assertEquals(0, rig.calls(revokePath))
        assertEquals(0, rig.calls("/v1/me"))
        assertIs<AccountState.SignedIn>(m.state.value)

        // confirmed the next time: revoked, then deleted
        apple.failure = null
        assertNull(m.deleteAccount(apple))
        assertEquals(listOf("u1" to "apple-code-3"), rig.fake.revokedAppleCodes)
        assertNull(rig.fake.users["u1"])
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_NOTICE), m.state.value)
    }

    @Test
    fun aFailedRevocationStillDeletesTheAccountAndSaysHowToFinish() = runTest {
        // Firebase or Apple failing (a server error, Apple's invalid_grant for a stale code)
        for (failure in listOf(500 to "INTERNAL_ERROR", 400 to "INVALID_IDP_RESPONSE : invalid_grant")) {
            val rig = Rig(this)
            rig.appleUser()
            val m = rig.signedIn()
            rig.fake.revokeFailure = failure
            assertNull(m.deleteAccount(FakeApple()), "$failure")
            assertEquals(1, rig.calls(revokePath))
            assertTrue(rig.fake.revokedAppleCodes.isEmpty())
            assertNull(rig.fake.users["u1"])
            assertEquals(AccountState.SignedOut(AccountManager.DELETED_APPLE_NOTICE), m.state.value)
            assertNull(rig.store.value)
        }
    }

    @Test
    fun aRevocationThatNeverAnswersDoesNotHoldTheDeletion() = runTest {
        val rig = Rig(this)
        rig.appleUser()
        val m = rig.signedIn()
        rig.fake.revokeDelayMillis = 10.minutes.inWholeMilliseconds
        val start = testScheduler.currentTime
        assertNull(m.deleteAccount(FakeApple()))
        assertTrue(testScheduler.currentTime - start <= AccountManager.REVOKE_TIMEOUT.inWholeMilliseconds + 1_000)
        assertNull(rig.fake.users["u1"])
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_APPLE_NOTICE), m.state.value)
    }

    @Test
    fun appleFailingOnItsOwnDeletesNothingUntilTheUserSkipsApple() = runTest {
        val rig = Rig(this)
        rig.appleUser()
        val m = rig.signedIn()
        // not a cancel nor the network: AuthenticationServices' own error (no Apple Account on the
        // device, closed), as KMPAuth gives it
        val apple = FakeApple(IllegalStateException("The operation couldn't be completed. (com.apple.AuthenticationServices.AuthorizationError 1000)"))
        assertEquals(DeleteRefusal("Apple couldn't confirm (AuthorizationError 1000). Nothing was deleted.", atApple = true), m.deleteAccount(apple))
        assertEquals(1, apple.asked)
        assertEquals(0, rig.calls(revokePath))
        assertEquals(0, rig.calls("/v1/me"))
        assertIs<AccountState.SignedIn>(m.state.value)
        assertTrue(rig.fake.users.containsKey("u1"))
        // an error without a code says less, and still deletes nothing
        apple.failure = IllegalStateException("Unable to fetch identity token")
        assertEquals(DeleteRefusal("Apple couldn't confirm. Nothing was deleted.", atApple = true), m.deleteAccount(apple))
        assertTrue(rig.fake.users.containsKey("u1"))

        // "Delete without Apple": deleted, and the notice says how to finish on Apple's side
        assertNull(m.deleteAccount(null))
        assertEquals(2, apple.asked)
        assertEquals(0, rig.calls(revokePath))
        assertNull(rig.fake.users["u1"])
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_APPLE_NOTICE), m.state.value)
    }

    @Test
    fun whereAppleCantBeAskedAnAppleAccountIsDeletedWithTheSettingsHint() = runTest {
        val rig = Rig(this)
        rig.appleUser()
        val m = rig.signedIn()
        assertTrue(m.signsInWithApple)
        assertNull(m.deleteAccount(null)) // Android, desktop
        assertEquals(0, rig.calls(revokePath))
        assertNull(rig.fake.users["u1"])
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_APPLE_NOTICE), m.state.value)
        assertTrue(AccountManager.APPLE_SETTINGS_HINT in AccountManager.DELETED_APPLE_NOTICE)
    }

    @Test
    fun offlineAnAppleAccountStaysUntilItCanBeDeleted() = runTest {
        val rig = Rig(this)
        rig.appleUser()
        val m = rig.signedIn()
        val stored = rig.store.value
        val apple = FakeApple()
        rig.fake.offline = true
        assertEquals(DeleteRefusal("Couldn't reach CavChat. Check your connection and try again."), m.deleteAccount(apple))
        assertIs<AccountState.SignedIn>(m.state.value)
        assertEquals(stored, rig.store.value)
        assertTrue(rig.fake.users.containsKey("u1"))

        // back online: Apple is asked again (a code serves once), revoked, deleted
        rig.fake.offline = false
        assertNull(m.deleteAccount(apple))
        assertEquals(2, apple.asked)
        assertEquals(listOf("u1" to "apple-code-2"), rig.fake.revokedAppleCodes)
        assertEquals(AccountState.SignedOut(AccountManager.DELETED_NOTICE), m.state.value)
    }

    @Test
    fun anAppleAccountDeletedElsewhereWhileAppleAskedSaysSo() = runTest {
        val rig = Rig(this)
        rig.appleUser()
        val m = rig.signedIn()
        // deleted on the web while the sheet was up
        val apple = FakeApple(onAsk = { rig.fake.deleteUser("u1") })
        assertEquals(DeleteRefusal(AccountManager.DELETE_SIGNED_OUT), m.deleteAccount(apple))
        assertTrue(rig.fake.revokedAppleCodes.isEmpty()) // Firebase no longer has the user
        assertEquals(AccountState.SignedOut(AccountManager.REVOKED_NOTICE), m.state.value)
        assertNull(rig.store.value)
    }

    @Test
    fun kmpAuthsLinkedProvidersReachTheAccount() {
        fun user(ids: List<String>, id: String?) = object : KMPAuthUser {
            override val uid = "u1"
            override val email: String? = null
            override val displayName: String? = null
            override val photoUrl: String? = null
            override val providerId = id
            override val providerIds = ids
            override val raw: Any? = null
        }
        assertTrue(user(listOf("apple.com"), "Firebase").toFirebaseUser().signsInWithApple)
        assertTrue(user(listOf("google.com", "apple.com"), "firebase").toFirebaseUser().signsInWithApple)
        assertFalse(user(listOf("google.com"), "firebase").toFirebaseUser().signsInWithApple)
        // a desktop session kept without its linked providers: the one it signed in with
        assertTrue(user(emptyList(), "apple.com").toFirebaseUser().signsInWithApple)
        assertEquals(emptyList(), user(emptyList(), null).toFirebaseUser().providers)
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
        assertTrue(e.isDevelopment)
    }

    @Test
    fun cavChatsOwnApiWrittenAnotherWayIsNotADevelopmentOne() {
        for (written in listOf("https://cavchat-api.bitlakelab.com/", " https://CAVCHAT-API.bitlakelab.com// ", "HTTPS://cavchat-api.bitlakelab.com")) {
            val e = AccountEndpoints.resolve(true, mapOf("account-api" to written))
            assertEquals(AccountEndpoints.API, e.api, written)
            assertFalse(e.isDevelopment, written)
            assertFalse(AccountEndpoints(api = written).isDevelopment, written)
        }
        assertEquals("http://127.0.0.1:9000/Base", AccountEndpoints.normalized("HTTP://127.0.0.1:9000/Base/"))
        assertTrue(AccountEndpoints(api = "https://cavchat-api.bitlakelab.com.evil.example").isDevelopment)
    }
}
