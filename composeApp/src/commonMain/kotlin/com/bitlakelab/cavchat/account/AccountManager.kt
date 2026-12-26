package com.bitlakelab.cavchat.account

import com.mmk.kmpauth.core.auth.KMPAuthNetworkException
import com.mmk.kmpauth.core.auth.KMPAuthUserCancelledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The user's name, email and picture, as Firebase knows them. */
data class AccountProfile(val name: String?, val email: String?, val photoUrl: String?) {
    /** The letter of the avatar when there is no picture. */
    val initial: String get() = (name?.trim()?.firstOrNull() ?: email?.firstOrNull() ?: '?').uppercase()
}

sealed interface AccountState {
    /** No account on this device; [notice] says why, when it just ended (declined, signed out remotely). */
    data class SignedOut(val notice: String? = null) : AccountState

    /** Signed in with Google or Apple: opening this device's session with CavChat. */
    data object Finishing : AccountState

    data class SignedIn(val profile: AccountProfile) : AccountState
}

/**
 * What is kept in the [SecureStore] while signed in: this device's CavChat session and who it
 * belongs to. The Firebase tokens are KMPAuth's, kept by it.
 */
@Serializable
internal data class StoredAccount(
    val uid: String,
    val sessionId: String,
    val deviceId: String? = null,
    val email: String? = null,
    val name: String? = null,
    val photoUrl: String? = null,
) {
    val profile: AccountProfile get() = AccountProfile(name, email, photoUrl)
}

/**
 * Why the account was not deleted: [message] for the user. [atApple]: it stopped at Apple's
 * confirmation, which the user may skip (the account is then deleted without revoking its Apple
 * tokens, and they remove CavChat from their Apple Account themselves).
 */
data class DeleteRefusal(val message: String, val atApple: Boolean = false)

/** What an earlier version kept (it signed in through the device link, with its own tokens). */
@Serializable
internal data class LegacyAccount(
    val idToken: String,
    val refreshToken: String,
    val idTokenExpiresAt: Long,
    val sessionId: String,
)

/**
 * The optional CavChat account: once the user has signed in with Google or Apple (KMPAuth, in
 * the UI), opening this device's session, the session heartbeat, revocation and signing out.
 *
 * Nothing here touches the network until the user signs in; signed out, the app never calls
 * the cloud. Every failure ends in a state the UI shows (or in nothing, for a heartbeat): none
 * of it blocks the app, which works the same signed out and offline.
 */
class AccountManager(
    private val cloud: CloudApi,
    private val firebase: FirebaseSession,
    private val store: SecureStore,
    private val device: suspend () -> DeviceInfo,
    private val scope: CoroutineScope,
    private val appVersion: String,
    private val now: () -> Instant = { Clock.System.now() },
    /** Ends the sign-in an earlier version kept; null leaves its session to the web. */
    private val legacyAuth: FirebaseAuthRest? = null,
    /** Revokes the Apple tokens of an account being deleted; null leaves them to the user. */
    private val appleRevocation: FirebaseAuthRest? = null,
) {
    @Volatile
    private var account: StoredAccount? = null
    private val _state = MutableStateFlow<AccountState>(AccountState.SignedOut())
    val state: StateFlow<AccountState> = _state.asStateFlow()

    private var signInJob: Job? = null
    private var lastHeartbeat: Instant? = null

    /** Bumped by every sign-in and sign-out, so a late step of an older one changes nothing. */
    @Volatile
    private var generation = 0

    val signedIn: Boolean get() = account != null

    /** This device's CavChat session while signed in: what secrets tied to the session are kept under. */
    val sessionId: String? get() = account?.sessionId

    init {
        val (stored, legacy) = load()
        val user = runCatching { firebase.currentUser() }.getOrNull()
        when {
            legacy != null -> {
                // The device link is gone: end that session and ask for Google or Apple instead.
                runCatching { store.clear() }
                _state.value = AccountState.SignedOut(UPGRADED_NOTICE)
                scope.launch { endLegacy(legacy) }
            }
            stored != null && user?.uid == stored.uid -> {
                account = stored
                _state.value = AccountState.SignedIn(stored.profile)
            }
            stored != null -> {
                // Firebase no longer has this user here (its data was cleared): signed out.
                runCatching { store.clear() }
                _state.value = AccountState.SignedOut(REVOKED_NOTICE)
                if (user != null) scope.launch { bestEffort { firebase.signOut() } }
            }
            // a Firebase user without a CavChat session (left by a reinstall): not signed in
            user != null -> scope.launch { bestEffort { firebase.signOut() } }
        }
    }

    // ---- signing in -------------------------------------------------------------------------

    /**
     * The user signed in with Google or Apple (KMPAuth's state, in the UI): opens this device's
     * session with CavChat, as the web does.
     */
    fun providerSignedIn() {
        when (_state.value) {
            AccountState.Finishing, is AccountState.SignedIn -> return
            else -> Unit
        }
        val user = firebase.currentUser()
        if (user == null) {
            _state.value = AccountState.SignedOut(NOT_FINISHED)
            return
        }
        val gen = ++generation
        _state.value = AccountState.Finishing
        signInJob = scope.launch { openSession(user, gen) }
    }

    /**
     * Test runs (the launch option `account-test-token`): [signIn] signs in to Firebase without
     * Google or Apple, while the account shows [AccountState.Finishing]; then as [providerSignedIn].
     */
    internal fun signInWith(signIn: suspend () -> Unit) {
        when (_state.value) {
            AccountState.Finishing, is AccountState.SignedIn -> return
            else -> Unit
        }
        val gen = ++generation
        _state.value = AccountState.Finishing
        signInJob = scope.launch {
            val user = try {
                signIn()
                firebase.currentUser()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (user == null) {
                if (gen == generation) _state.value = AccountState.SignedOut(NOT_FINISHED)
                return@launch
            }
            openSession(user, gen)
        }
    }

    /** The provider's sign-in failed: [notice] says why, null when the user cancelled it. */
    fun providerFailed(notice: String?) {
        if (_state.value is AccountState.SignedOut) _state.value = AccountState.SignedOut(notice)
    }

    /** Stops opening the session (it takes too long): signed out again. */
    fun cancelSignIn() {
        if (_state.value != AccountState.Finishing) return
        signInJob?.cancel()
        val gen = ++generation
        _state.value = AccountState.SignedOut()
        scope.launch { if (gen == generation) bestEffort { firebase.signOut() } }
    }

    /** Hides the notice of the signed-out state. */
    fun dismissNotice() {
        if ((_state.value as? AccountState.SignedOut)?.notice != null) _state.value = AccountState.SignedOut()
    }

    private suspend fun openSession(user: FirebaseUser, gen: Int) {
        val opened = try {
            cloud.openSession(firebase.idToken(), device().clean())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (gen != generation) return
            bestEffort { firebase.signOut() }
            _state.value = AccountState.SignedOut(openFailure(e))
            return
        }
        if (gen != generation) return
        val stored = StoredAccount(
            uid = user.uid,
            sessionId = opened.session.id,
            deviceId = opened.device?.id ?: opened.session.deviceId,
            email = user.email,
            name = user.name,
            photoUrl = user.photoUrl,
        )
        save(stored)
        account = stored
        lastHeartbeat = now() // the session was opened just now
        _state.value = AccountState.SignedIn(stored.profile)
    }

    // ---- while signed in -----------------------------------------------------------------------

    /** App start and every return to the foreground: a heartbeat, at most every ten minutes. */
    fun onForeground() {
        if (account == null) return
        val t = now()
        val last = lastHeartbeat
        if (last != null && t - last < HEARTBEAT_EVERY) return
        lastHeartbeat = t
        scope.launch { heartbeat() }
    }

    /** Marks the session as seen; true when the API answered. */
    suspend fun heartbeat(): Boolean = authorized { cloud.heartbeat(it, appVersion); true } ?: false

    /**
     * Signs out: this device forgets the account at once, then the session is ended on the
     * server, best effort (offline, it stays listed until the user ends it on the web), and
     * KMPAuth signs out of Firebase.
     */
    fun signOut() {
        val acc = account
        signInJob?.cancel()
        val gen = ++generation
        wipe()
        _state.value = AccountState.SignedOut()
        scope.launch {
            // the token first: once Firebase signs out there is none
            val token = if (acc != null) withTimeoutOrNull(10.seconds) { bestEffort { firebase.idToken() } } else null
            if (gen == generation) bestEffort { firebase.signOut() } // not the user of a newer sign-in
            if (acc != null && token != null) {
                withTimeoutOrNull(15.seconds) { bestEffort { cloud.endCurrentSession(CloudAuth(token, acc.sessionId)) } }
            }
        }
    }

    /**
     * Whether the signed-in account is linked to Sign in with Apple: deleting it then revokes its
     * Apple tokens, where the user can confirm with Apple ([deleteAccount]).
     */
    val signsInWithApple: Boolean
        get() = account != null && runCatching { firebase.currentUser() }.getOrNull()?.signsInWithApple == true

    /**
     * Deletes the account (`DELETE /v1/me`): the cloud deletes the Firebase user and everything it
     * keeps about the account (devices, sessions), which signs it out everywhere, CavCode
     * included. Then this device forgets it, as a sign-out does; what is on the device stays.
     * Null once deleted (or with no account to delete); otherwise why not, for the user to read,
     * with the account still signed in here unless the failure signed it out.
     *
     * An account linked to Sign in with Apple has its Apple tokens revoked first (App Store Review
     * Guideline 5.1.1(v)): [confirmWithApple] asks the user to confirm with Apple, for a fresh
     * authorization code, and Firebase revokes the tokens with it, while the user still exists.
     * If Apple doesn't confirm (closed, no connection, no Apple Account on the device), nothing is
     * deleted and the refusal says so, [DeleteRefusal.atApple]: the user may try again, or delete
     * without Apple by calling this again with no [confirmWithApple]. When Firebase or Apple refuse
     * the revocation itself, the account is deleted all the same (the user asked for that, and
     * only they can finish it), and the notice says where to remove CavChat from their Apple
     * Account; as it does where Apple can't be asked ([confirmWithApple] null: Android, desktop).
     */
    suspend fun deleteAccount(confirmWithApple: AppleConfirmation? = null): DeleteRefusal? {
        val acc = account ?: return null
        val apple = signsInWithApple
        var appleRevoked = false
        val revocation = appleRevocation
        if (apple && confirmWithApple != null && revocation != null) {
            val code = try {
                confirmWithApple.authorizationCode()
            } catch (e: CancellationException) {
                throw e
            } catch (_: KMPAuthUserCancelledException) {
                return DeleteRefusal(APPLE_CANCELLED, atApple = true)
            } catch (_: KMPAuthNetworkException) {
                return DeleteRefusal(APPLE_UNREACHABLE, atApple = true)
            } catch (e: Exception) {
                val detail = appleErrorDetail(e)
                println("CavChat account: Apple did not confirm the deletion (${detail ?: e::class.simpleName})")
                return DeleteRefusal(appleFailed(detail), atApple = true)
            }
            // signed out (revoked, or by the user elsewhere in the app) while Apple asked
            if (account?.sessionId != acc.sessionId) return DeleteRefusal(DELETE_SIGNED_OUT)
            when (revokeApple(acc, code, revocation)) {
                Revocation.Revoked -> appleRevoked = true
                Revocation.Failed -> Unit
                Revocation.SignedOut -> return DeleteRefusal(DELETE_SIGNED_OUT)
            }
        }
        val deleted = try {
            authorizedOrThrow { cloud.deleteAccount(it); true }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return DeleteRefusal(deleteFailure(e))
        }
        // null: signed out on the way (the session or the user was already gone)
        if (deleted == null) return DeleteRefusal(DELETE_SIGNED_OUT)
        signInJob?.cancel()
        val gen = ++generation
        wipe()
        _state.value = AccountState.SignedOut(if (apple && !appleRevoked) DELETED_APPLE_NOTICE else DELETED_NOTICE)
        scope.launch { if (gen == generation) bestEffort { firebase.signOut() } }
        return null
    }

    private enum class Revocation { Revoked, Failed, SignedOut }

    /** Revokes the account's Apple tokens with [code]; a failure is only logged, by its kind. */
    private suspend fun revokeApple(acc: StoredAccount, code: String, revocation: FirebaseAuthRest): Revocation {
        val why = try {
            val token = token(acc, force = false) ?: return Revocation.SignedOut
            val done = withTimeoutOrNull(REVOKE_TIMEOUT) { revocation.revokeAppleToken(token, code); true }
            if (done == true) return Revocation.Revoked
            "timeout"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failureKind(e)
        }
        logAppleNotRevoked(why)
        return Revocation.Failed
    }

    /** Firebase's reason (`INVALID_ACTION` …) or the failure's type: never a token or a code. */
    private fun failureKind(e: Exception): String = (e as? FirebaseAuthException)?.reason ?: e::class.simpleName ?: "unknown"

    private fun logAppleNotRevoked(why: String) = println("CavChat account: the Apple tokens were not revoked ($why)")

    /**
     * Apple's error as "AuthorizationError 1000", out of the message KMPAuth gives it, which ends
     * with the error's domain and code; null for anything else.
     */
    private fun appleErrorDetail(e: Exception): String? =
        Regex("""\(([\w.]+)\s+(-?\d+)\)\s*$""").find(e.message.orEmpty())?.let { "${it.groupValues[1].substringAfterLast('.')} ${it.groupValues[2]}" }

    private fun deleteFailure(e: Exception): String = when {
        e is CloudApiException && e.status == 429 -> "Too many attempts. Wait a minute and try again."
        e is CloudApiException -> "Your account couldn't be deleted right now (${e.message}). Try again later."
        else -> "Couldn't reach CavChat. Check your connection and try again."
    }

    /**
     * Runs [call] with a fresh ID token. Revocation (the session ended on the web, "sign out
     * everywhere", the Firebase user gone) signs out locally with a notice; anything else
     * (offline, a server error) gives null and changes nothing.
     */
    internal suspend fun <T : Any> authorized(call: suspend (CloudAuth) -> T): T? =
        try {
            authorizedOrThrow(call)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /**
     * [authorized] for callers that show what went wrong: null when signed out (or signed out
     * now, by revocation), any other failure thrown.
     */
    internal suspend fun <T : Any> authorizedOrThrow(call: suspend (CloudAuth) -> T): T? {
        val acc = account ?: return null
        var token = token(acc, force = false) ?: return null
        var attempt = 0
        while (true) {
            try {
                return call(CloudAuth(token, acc.sessionId))
            } catch (e: CloudApiException) {
                when {
                    e.status == 401 && e.code in REVOKED_CODES -> {
                        revoked(acc)
                        return null
                    }
                    // a token the server no longer takes (clock skew): one retry with a new one
                    e.status == 401 && attempt == 0 -> token = token(acc, force = true) ?: return null
                    else -> throw e
                }
            }
            attempt++
        }
    }

    /**
     * The signed-in user's Firebase ID token for a service that checks it itself (Support), a new
     * one with [forceRefresh]; null signed out, or when none can be had now.
     */
    internal suspend fun idToken(forceRefresh: Boolean = false): String? {
        val acc = account ?: return null
        return try {
            token(acc, forceRefresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** An ID token from Firebase; null with a sign-out when the user is gone, other failures thrown. */
    private suspend fun token(acc: StoredAccount, force: Boolean): String? = try {
        firebase.idToken(force)
    } catch (e: FirebaseSessionException) {
        if (!e.revoked) throw e
        revoked(acc)
        null
    }

    private fun revoked(acc: StoredAccount) {
        if (account?.sessionId != acc.sessionId) return
        val gen = ++generation
        wipe()
        _state.value = AccountState.SignedOut(REVOKED_NOTICE)
        scope.launch { if (gen == generation) bestEffort { firebase.signOut() } }
    }

    /** Ends the session of an earlier version's device-link sign-in, with its own tokens. */
    private suspend fun endLegacy(old: LegacyAccount) {
        val auth = legacyAuth ?: return
        withTimeoutOrNull(20.seconds) {
            bestEffort {
                val token = if (old.idTokenExpiresAt - now().toEpochMilliseconds() > 60_000) old.idToken
                else auth.refresh(old.refreshToken).idToken
                cloud.endCurrentSession(CloudAuth(token, old.sessionId))
            }
        }
    }

    // ---- storage ---------------------------------------------------------------------------------

    /** The account kept on this device, or the one an earlier version kept. */
    private fun load(): Pair<StoredAccount?, LegacyAccount?> {
        val text = runCatching { store.read() }.getOrNull() ?: return null to null
        return runCatching {
            val o = AccountJson.parseToJsonElement(text).jsonObject
            if ("refreshToken" in o) null to AccountJson.decodeFromJsonElement(LegacyAccount.serializer(), o)
            else AccountJson.decodeFromJsonElement(StoredAccount.serializer(), o) to null
        }.getOrElse {
            runCatching { store.clear() }
            null to null
        }
    }

    /** Keeps the account for the next start; if the store refuses, it lasts until the app quits. */
    private fun save(acc: StoredAccount) {
        runCatching { store.write(AccountJson.encodeToString(StoredAccount.serializer(), acc)) }
            .onFailure { println("CavChat account: could not keep the sign-in on this device (${it.message})") }
    }

    private fun wipe() {
        account = null
        lastHeartbeat = null
        runCatching { store.clear() }
    }

    private fun openFailure(e: Exception): String = when {
        e is CloudApiException && e.status == 429 -> "Too many sign-in attempts. Wait a minute and try again."
        e is CloudApiException && e.status == 401 -> "CavChat couldn't confirm your sign-in. Try again."
        e is CloudApiException -> "Signing in is not available right now (${e.message}). Try again later."
        e is FirebaseSessionException -> NOT_FINISHED
        else -> "Couldn't reach CavChat. Check your connection and try again."
    }

    /** Runs [block], giving null instead of failing (cancellation still cancels). */
    private suspend fun <T> bestEffort(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        val HEARTBEAT_EVERY: Duration = 10.minutes
        val REVOKED_CODES = setOf("session_revoked", "token_revoked")
        const val NOT_FINISHED = "Signing in did not finish. Try again."
        const val REVOKED_NOTICE =
            "You were signed out of your CavChat account on this device. Your conversations are still here; sign in again whenever you like."
        const val DELETED_NOTICE =
            "Your CavChat account was deleted. Your conversations, models and settings are still on this device."
        /** Where an Apple account's user removes CavChat from it themselves. */
        const val APPLE_SETTINGS_HINT =
            "You can also remove CavChat from your Apple Account, in its settings under Sign in with Apple."
        const val DELETED_APPLE_NOTICE = "$DELETED_NOTICE $APPLE_SETTINGS_HINT"
        const val APPLE_CANCELLED =
            "Your account signs in with Apple, so deleting it asks Apple to confirm first. Nothing was deleted."
        const val APPLE_UNREACHABLE = "Couldn't reach Apple. Check your connection and try again. Nothing was deleted."
        fun appleFailed(detail: String?): String = "Apple couldn't confirm" + (detail?.let { " ($it)" } ?: "") + ". Nothing was deleted."
        val REVOKE_TIMEOUT: Duration = 20.seconds
        const val DELETE_SIGNED_OUT =
            "You were signed out before the account could be deleted. Sign in again to delete it, or delete it on the web."
        const val UPGRADED_NOTICE =
            "CavChat now signs in with Google or Apple. Sign in again to see your devices; your conversations are still here."
    }
}
