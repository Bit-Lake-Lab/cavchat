package com.bitlakelab.cavchat.account

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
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

    /** Asking the API for a code. */
    data object Starting : AccountState

    /** Waiting for the user to approve [userCode] in the browser. */
    data class Linking(
        val userCode: String,
        val verificationUrl: String,
        val verificationUrlComplete: String,
        val expiresAt: Instant,
        val browserOpened: Boolean,
    ) : AccountState

    /** Approved: exchanging the token for a Firebase session. */
    data object Finishing : AccountState

    data class SignedIn(val profile: AccountProfile) : AccountState
}

/** What is kept in the [SecureStore] while signed in. */
@Serializable
internal data class StoredAccount(
    val uid: String? = null,
    val idToken: String,
    val refreshToken: String,
    /** When [idToken] expires, epoch milliseconds. */
    val idTokenExpiresAt: Long,
    val sessionId: String,
    val deviceId: String? = null,
    val email: String? = null,
    val name: String? = null,
    val photoUrl: String? = null,
) {
    val profile: AccountProfile get() = AccountProfile(name, email, photoUrl)
    val auth: CloudAuth get() = CloudAuth(idToken, sessionId)
}

/**
 * The optional CavChat account: signing in through the browser (the device link), keeping the
 * Firebase session fresh, the session heartbeat and signing out.
 *
 * Nothing here touches the network until the user taps "Sign in"; signed out, the app never
 * calls the cloud. Every failure ends in a state the UI shows (or in nothing, for a heartbeat):
 * none of it blocks the app, which works the same signed out and offline.
 */
class AccountManager(
    private val cloud: CloudApi,
    private val auth: FirebaseAuthRest,
    private val store: SecureStore,
    private val device: suspend () -> DeviceInfo,
    private val openUrl: (String) -> Boolean,
    private val scope: CoroutineScope,
    private val appVersion: String,
    private val now: () -> Instant = { Clock.System.now() },
) {
    @Volatile
    private var account: StoredAccount? = load()
    private val _state = MutableStateFlow<AccountState>(account?.let { AccountState.SignedIn(it.profile) } ?: AccountState.SignedOut())
    val state: StateFlow<AccountState> = _state.asStateFlow()

    private val refreshLock = Mutex()
    private var linkJob: Job? = null
    private var lastHeartbeat: Instant? = null

    val signedIn: Boolean get() = account != null

    // ---- signing in -------------------------------------------------------------------------

    /** Starts the device link: a code, the browser at the approval page, then polling. */
    fun startLink() {
        when (_state.value) {
            AccountState.Starting, is AccountState.Linking, AccountState.Finishing, is AccountState.SignedIn -> return
            else -> Unit
        }
        _state.value = AccountState.Starting
        linkJob = scope.launch {
            val start = try {
                cloud.startLink(device().clean())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = AccountState.SignedOut(startFailure(e))
                return@launch
            }
            val expires = runCatching { Instant.parse(start.expiresAt) }.getOrNull() ?: (now() + 10.minutes)
            val opened = runCatching { openUrl(start.verificationUrlComplete) }.getOrDefault(false)
            _state.value = AccountState.Linking(start.userCode, start.verificationUrl, start.verificationUrlComplete, expires, opened)
            poll(start, expires)
        }
    }

    /** Opens the approval page again (the user closed it, or it never opened). */
    fun openBrowserAgain() {
        (_state.value as? AccountState.Linking)?.let { runCatching { openUrl(it.verificationUrlComplete) } }
    }

    fun cancelLink() {
        linkJob?.cancel()
        linkJob = null
        when (_state.value) {
            AccountState.Starting, is AccountState.Linking, AccountState.Finishing -> _state.value = AccountState.SignedOut()
            else -> Unit
        }
    }

    /** Hides the notice of the signed-out state. */
    fun dismissNotice() {
        if ((_state.value as? AccountState.SignedOut)?.notice != null) _state.value = AccountState.SignedOut()
    }

    private suspend fun poll(start: LinkStart, expires: Instant) {
        var interval = start.interval.coerceIn(1, 60).seconds
        while (true) {
            delay(interval)
            if (now() >= expires) return linkEnded(EXPIRED)
            val result = try {
                cloud.pollLink(start.linkId, start.pollSecret)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudApiException) {
                when {
                    // RFC 8628's rule: polling too fast adds five seconds
                    e.status == 429 -> { interval += 5.seconds; continue }
                    e.status == 410 || e.code == "expired" -> return linkEnded(EXPIRED)
                    e.status == 404 -> return linkEnded("This sign-in request is no longer valid. Try again.")
                    e.status >= 500 -> continue
                    else -> return linkEnded("Signing in did not finish (${e.message}). Try again.")
                }
            } catch (e: Exception) {
                continue // offline for a moment: keep asking until the code expires
            }
            when (result.status) {
                "pending" -> continue
                "approved" -> return finish(result)
                "denied" -> return linkEnded("The sign-in was declined in the browser.")
                "expired" -> return linkEnded(EXPIRED)
                "consumed" -> return linkEnded("This sign-in was already used. Try again.")
                else -> continue
            }
        }
    }

    private suspend fun finish(poll: LinkPoll) {
        val token = poll.customToken
        val session = poll.session
        if (token == null || session == null) return linkEnded("Signing in did not finish. Try again.")
        _state.value = AccountState.Finishing
        val tokens = try {
            auth.signInWithCustomToken(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return linkEnded("Signing in did not finish. Try again.")
        }
        val profile = try {
            auth.lookup(tokens.idToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // the name and picture are a nicety: signed in without them
        }
        val stored = StoredAccount(
            uid = profile?.uid ?: tokens.uid,
            idToken = tokens.idToken,
            refreshToken = tokens.refreshToken,
            idTokenExpiresAt = (now() + tokens.expiresInSeconds.seconds).toEpochMilliseconds(),
            sessionId = session.id,
            deviceId = poll.device?.id ?: session.deviceId,
            email = profile?.email,
            name = profile?.name,
            photoUrl = profile?.photoUrl,
        )
        save(stored)
        account = stored
        lastHeartbeat = now() // the session was opened just now
        _state.value = AccountState.SignedIn(stored.profile)
    }

    private fun linkEnded(notice: String) {
        _state.value = AccountState.SignedOut(notice)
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
     * Signs out: the tokens are wiped from this device at once, then the session is ended on
     * the server, best effort (offline, it stays listed until the user ends it on the web).
     */
    fun signOut() {
        val acc = account
        wipe()
        _state.value = AccountState.SignedOut()
        if (acc == null) return
        scope.launch {
            withTimeoutOrNull(15.seconds) {
                try {
                    val fresh = if (needsRefresh(acc)) refreshed(acc) else acc
                    if (fresh != null) cloud.endCurrentSession(fresh.auth)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Runs [call] with a fresh ID token. Revocation (the session ended on the web, "sign out
     * everywhere", the refresh token no longer valid) signs out locally with a notice; anything
     * else (offline, a server error) gives null and changes nothing.
     */
    internal suspend fun <T : Any> authorized(call: suspend (CloudAuth) -> T): T? {
        var acc = freshAccount() ?: return null
        repeat(2) { attempt ->
            try {
                return call(acc.auth)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudApiException) {
                when {
                    e.status == 401 && e.code in REVOKED_CODES -> {
                        revoked(acc)
                        return null
                    }
                    // a token the server no longer takes (clock skew): one retry with a new one
                    e.status == 401 && attempt == 0 -> acc = freshAccount(force = true) ?: return null
                    else -> return null
                }
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    /** The account with an ID token valid for at least five more minutes, refreshed if needed. */
    private suspend fun freshAccount(force: Boolean = false): StoredAccount? = refreshLock.withLock {
        val acc = account ?: return null
        if (!force && !needsRefresh(acc)) return acc
        try {
            val updated = refreshed(acc) ?: return null
            // signed out (or in again) while refreshing: keep what is there now
            if (account?.sessionId != acc.sessionId) return null
            save(updated)
            account = updated
            updated
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthException) {
            if (e.reason in FATAL_REFRESH) {
                revoked(acc)
                null
            } else {
                acc.takeIf { !force && it.idTokenExpiresAt > now().toEpochMilliseconds() }
            }
        } catch (e: Exception) {
            // offline: the current token while it lasts
            acc.takeIf { !force && it.idTokenExpiresAt > now().toEpochMilliseconds() }
        }
    }

    private fun needsRefresh(acc: StoredAccount): Boolean =
        acc.idTokenExpiresAt - now().toEpochMilliseconds() < REFRESH_BEFORE.inWholeMilliseconds

    private suspend fun refreshed(acc: StoredAccount): StoredAccount? {
        val t = auth.refresh(acc.refreshToken)
        return acc.copy(
            idToken = t.idToken,
            refreshToken = t.refreshToken,
            idTokenExpiresAt = (now() + t.expiresInSeconds.seconds).toEpochMilliseconds(),
            uid = acc.uid ?: t.uid,
        )
    }

    private fun revoked(acc: StoredAccount) {
        if (account?.sessionId != acc.sessionId) return
        wipe()
        _state.value = AccountState.SignedOut(REVOKED_NOTICE)
    }

    // ---- storage ---------------------------------------------------------------------------------

    private fun load(): StoredAccount? {
        val text = runCatching { store.read() }.getOrNull() ?: return null
        return runCatching { AccountJson.decodeFromString(StoredAccount.serializer(), text) }.getOrElse {
            runCatching { store.clear() }
            null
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

    private fun startFailure(e: Exception): String = when {
        e is CloudApiException && e.status == 429 -> "Too many sign-in attempts. Wait a minute and try again."
        e is CloudApiException -> "Signing in is not available right now (${e.message}). Try again later."
        else -> "Couldn't reach CavChat. Check your connection and try again."
    }

    companion object {
        val HEARTBEAT_EVERY: Duration = 10.minutes
        val REFRESH_BEFORE: Duration = 5.minutes
        val REVOKED_CODES = setOf("session_revoked", "token_revoked")
        val FATAL_REFRESH = setOf("INVALID_REFRESH_TOKEN", "USER_NOT_FOUND", "TOKEN_EXPIRED", "USER_DISABLED")
        const val EXPIRED = "The code expired before it was approved. Try again."
        const val REVOKED_NOTICE =
            "You were signed out of your CavChat account on this device. Your conversations are still here; sign in again whenever you like."
    }
}
