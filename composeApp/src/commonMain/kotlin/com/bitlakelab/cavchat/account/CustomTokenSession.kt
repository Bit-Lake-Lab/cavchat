package com.bitlakelab.cavchat.account

import kotlinx.coroutines.CancellationException
import kotlin.time.Clock

/**
 * A [FirebaseSession] over Firebase's REST API with a custom token: what stands in for KMPAuth
 * (Google, Apple) in the tests and in test runs of the app (the launch option
 * `account-test-token`), against a fake cloud or the real project. A custom token is minted
 * with the project's service account, so taking one grants nothing a user could not already do.
 * Like the SDKs, it refreshes the ID token when less than five minutes are left.
 */
class CustomTokenSession(
    private val auth: FirebaseAuthRest,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : FirebaseSession {
    private var tokens: FirebaseTokens? = null
    private var expiresAt = 0L
    private var user: FirebaseUser? = null
    var signOuts = 0
        private set

    /** The provider's part: signed in with Firebase, as KMPAuth leaves it. */
    suspend fun signIn(customToken: String): FirebaseUser {
        val t = auth.signInWithCustomToken(customToken)
        tokens = t
        expiresAt = now() + t.expiresInSeconds * 1000
        val profile = auth.lookup(t.idToken)
        return FirebaseUser(profile?.uid ?: t.uid ?: "?", profile?.email, profile?.name, profile?.photoUrl, profile?.providers.orEmpty())
            .also { user = it }
    }

    override fun currentUser(): FirebaseUser? = user

    override suspend fun idToken(forceRefresh: Boolean): String {
        val t = tokens ?: throw FirebaseSessionException(revoked = true, message = "No signed-in user")
        if (!forceRefresh && expiresAt - now() > 5 * 60_000) return t.idToken
        try {
            val r = auth.refresh(t.refreshToken)
            tokens = r
            expiresAt = now() + r.expiresInSeconds * 1000
            return r.idToken
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is FirebaseAuthException && e.reason in FATAL) throw FirebaseSessionException(true, e.reason, e)
            // offline, or Firebase failing: the current token while it lasts
            if (!forceRefresh && expiresAt > now()) return t.idToken
            throw FirebaseSessionException(false, e.message ?: "refresh failed", e)
        }
    }

    override suspend fun signOut() {
        tokens = null
        user = null
        signOuts++
    }

    private companion object {
        val FATAL = setOf("INVALID_REFRESH_TOKEN", "USER_NOT_FOUND", "TOKEN_EXPIRED", "USER_DISABLED")
    }
}
