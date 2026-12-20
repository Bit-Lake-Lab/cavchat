package com.bitlakelab.cavchat.cavcode.local

import com.bitlakelab.cavchat.account.CloudApiException
import com.bitlakelab.cavchat.account.IssuedCertificate
import com.bitlakelab.cavchat.account.SecureStore
import com.bitlakelab.cavchat.p2p.P2pEngine
import com.bitlakelab.cavchat.p2p.P2pException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The two calls of DIRECT.md §5.2, as the signed-in account (an interface so tests can count and fail them). */
interface CertificateApi {
    /** `POST /v1/remote/certificate` with the engine's `cert_proof` answer as the body. */
    suspend fun issue(proof: String): IssuedCertificate

    /** `GET /v1/remote/revocations`. */
    suspend fun revocations(): List<String>
}

/** The timings of DIRECT.md §5.2 and the client's choices around them (milliseconds). */
data class LocalTiming(
    /** A certificate with less than this left is renewed. */
    val renewBefore: Long = 3L * DAY,
    /** How often renewal is checked while the app uses local sessions. */
    val renewalCheck: Long = DAY,
    /** How often the revocation list is fetched while the app uses local sessions. */
    val revocations: Long = 10L * MINUTE,
    /** The wait after a failed certificate request; it doubles with each failure in a row, up to [renewRetryMax]. */
    val renewRetry: Long = 2L * MINUTE,
    val renewRetryMax: Long = 6L * HOUR,
    /** The least time between two certificate requests (the API takes 10 an hour per session). */
    val renewMinInterval: Long = MINUTE,
    /** How long a dial to a listed computer waits for a fresh revocation list before it uses the last one (offline). */
    val revocationsBeforeDial: Long = 2_000,
    /** The same for a computer the account does not list (found only here), which needs a fresh list while online. */
    val revocationsBeforeUnlistedDial: Long = 8_000,
    /** A list fetched this recently counts as fresh for a dial. */
    val revocationsFresh: Long = MINUTE,
) {
    companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60L * MINUTE
        const val DAY = 24L * HOUR
    }
}

/** How fetching the revocation list went. */
enum class RevocationFetch {
    Fetched,

    /** No answer from the account API: a network error, or none in time (offline). */
    Unreachable,

    /** The account API answered with an error: the network is up, but there is no list. */
    Refused,
}

/** The revocation list a local dial goes ahead with (DIRECT.md §5.2). */
sealed interface RevocationCheck {
    /** Fetched for this dial, or within [LocalTiming.revocationsFresh]. */
    data object Fresh : RevocationCheck

    /** Not fresh: the last list, fetched at [fetchedAt] (Unix milliseconds; null: never), and why. */
    data class Stale(val fetchedAt: Long?, val why: RevocationFetch) : RevocationCheck
}

/** The identity the engine holds for local sessions, from its verified certificate (times in Unix seconds). */
data class LocalIdentityInfo(val acct: String, val dev: String, val sid: String, val exp: Long)

/**
 * This device's certificate for local sessions (DIRECT.md §5.2), kept in the engine.
 *
 * At start it is read back from [store] (bound to the account session), so local sessions keep
 * working offline until it expires. A new one is requested from the account API when there is
 * none or less than [LocalTiming.renewBefore] is left, with a backoff after failures that honours
 * `Retry-After`. Every certificate goes to the engine with the pinned [authorities], the last
 * revocation list and the discovery key, and is stored only once the engine took it.
 */
class LocalIdentity(
    private val engine: P2pEngine,
    private val api: CertificateApi,
    private val store: SecureStore,
    private val authorities: List<Authority>,
    /** The account session the certificate is for; null when signed out. */
    private val sessionId: () -> String?,
    /** Unix milliseconds. */
    internal val now: () -> Long,
    private val timing: LocalTiming = LocalTiming(),
) {
    private val lock = Mutex()
    private val _identity = MutableStateFlow<LocalIdentityInfo?>(null)

    /** What the engine holds, as last seen; null when it holds no certificate. */
    val identity: StateFlow<LocalIdentityInfo?> = _identity.asStateFlow()

    private var revoked: List<String> = emptyList()

    /** When [revoked] was fetched (Unix milliseconds), null when never. */
    private var revokedAt: Long? = null
    private var failures = 0
    private var notBefore = 0L

    /**
     * Makes sure the engine holds a certificate (from the store, else from the account API) and
     * renews one with less than [LocalTiming.renewBefore] left; the previous one stays in use
     * while a renewal fails. Without [request] only the stored one is used (no account API call).
     * True when the engine holds one afterwards.
     */
    suspend fun ensure(request: Boolean = true): Boolean = lock.withLock {
        val endpoint = engine.start() ?: return@withLock false
        val held = held()
        if (held == null) {
            val stored = runCatching { store.read() }.getOrNull()
                ?.let { StoredCertificate.decode(it, endpoint, now()) }
            if (stored != null) {
                // a list fetched since (this run) is newer than the stored one
                if (revokedAt == null || stored.revokedAt > revokedAt!!) {
                    revoked = stored.revoked
                    revokedAt = stored.revokedAt.takeIf { it > 0 }
                }
                // a certificate the engine no longer takes (another authority, a revoked session) is dropped
                if (configure(stored.certificate, stored.discoveryKey) == null) runCatching { store.clear() }
            }
        }
        val info = held() ?: _identity.value
        if (info != null && info.exp * 1000 - now() > timing.renewBefore) return@withLock true
        if (!request) return@withLock info != null
        requestCertificate(endpoint)
        held() != null
    }

    /**
     * Fetches the revocation list and gives it to the engine, which closes local sessions with a
     * listed host. When it cannot be fetched the last list stays.
     */
    suspend fun refreshRevocations(): RevocationFetch {
        val list = try {
            api.revocations()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudApiException) {
            return RevocationFetch.Refused
        } catch (_: Exception) {
            return RevocationFetch.Unreachable
        }
        lock.withLock {
            val at = now()
            revoked = list
            revokedAt = at
            if (_identity.value != null) runCatching { engine.call("set_revoked", buildJsonObject { putStrings("revoked", list) }) }
            val endpoint = engine.endpointId ?: return@withLock
            val stored = runCatching { store.read() }.getOrNull()?.let { StoredCertificate.decode(it, endpoint, now()) } ?: return@withLock
            runCatching { store.write(stored.copy(revoked = list, revokedAt = at).encode()) }
        }
        return RevocationFetch.Fetched
    }

    /**
     * The revocation list for a dial: fresh when it was fetched within [LocalTiming.revocationsFresh],
     * else fetched now, waiting at most [wait]; otherwise the last one, and why there is no newer.
     */
    suspend fun checkRevocations(wait: Long): RevocationCheck {
        val last = lock.withLock { revokedAt }
        if (last != null && now() - last in 0 until timing.revocationsFresh) return RevocationCheck.Fresh
        return when (val fetch = withTimeoutOrNull(wait) { refreshRevocations() } ?: RevocationFetch.Unreachable) {
            RevocationFetch.Fetched -> RevocationCheck.Fresh
            else -> RevocationCheck.Stale(lock.withLock { revokedAt }, fetch)
        }
    }

    /** Sign-out (§5.1, §5.2): the engine forgets the certificate and closes local sessions; the store is cleared. */
    suspend fun clear() = lock.withLock {
        if (engine.isRunning) runCatching { engine.call("local_clear") }
        runCatching { store.clear() }
        _identity.value = null
        revoked = emptyList()
        revokedAt = null
        failures = 0
        notBefore = 0L
    }

    /** What the engine holds now (its `status`), which also notices an engine that started again. */
    private suspend fun held(): LocalIdentityInfo? {
        val local = runCatching { engine.call("status")["local"] as? JsonObject }.getOrNull()
        val info = if (local?.bool("configured") == true) {
            val acct = local.text("acct")
            val dev = local.text("dev")
            val sid = local.text("sid")
            val exp = (local["exp"] as? JsonPrimitive)?.longOrNull
            if (acct != null && dev != null && sid != null && exp != null && exp * 1000 > now()) LocalIdentityInfo(acct, dev, sid, exp) else null
        } else {
            null
        }
        _identity.value = info
        return info
    }

    /** Hands a certificate to the engine; the identity it took, or null when it refused it. */
    private suspend fun configure(certificate: String, discoveryKey: String): LocalIdentityInfo? {
        val reply = try {
            engine.call(
                "local_config",
                buildJsonObject {
                    put("certificate", certificate)
                    put("authorities", buildJsonArray {
                        authorities.forEach { a -> add(buildJsonObject { put("kid", a.kid); put("public_key", a.publicKey) }) }
                    })
                    putStrings("revoked", revoked)
                    put("discovery_key", discoveryKey)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val info = LocalIdentityInfo(
            acct = reply.text("acct") ?: return null,
            dev = reply.text("dev") ?: return null,
            sid = reply.text("sid") ?: return null,
            exp = (reply["exp"] as? JsonPrimitive)?.longOrNull ?: return null,
        )
        _identity.value = info
        return info
    }

    /** Asks the account API for a certificate unless the backoff says to wait. */
    private suspend fun requestCertificate(endpoint: String) {
        val t = now()
        if (t < notBefore) return
        val session = sessionId() ?: return
        notBefore = t + timing.renewMinInterval
        try {
            val proof = engine.call("cert_proof", buildJsonObject { put("session_id", session) })
            // the body is the proof alone (DIRECT.md §5.2), not the rest of the engine's reply
            val body = buildJsonObject {
                for (field in PROOF_FIELDS) put(field, proof.text(field) ?: throw P2pException("INTERNAL", "cert_proof gave no $field"))
            }
            val issued = api.issue(body.toString())
            val info = configure(issued.certificate, issued.discoveryKey)
                ?: throw P2pException("CERT_INVALID", "the engine refused the certificate")
            val stored = StoredCertificate(
                endpointId = endpoint,
                certificate = issued.certificate,
                expiresAt = info.exp * 1000,
                discoveryKey = issued.discoveryKey,
                revoked = revoked,
                revokedAt = revokedAt ?: 0,
            )
            runCatching { store.write(stored.encode()) }
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures++
            val backoff = (timing.renewRetry shl (failures - 1).coerceIn(0, 20)).coerceAtMost(timing.renewRetryMax)
            val asked = ((e as? CloudApiException)?.retryAfterSeconds ?: 0L) * 1000
            notBefore = now() + maxOf(backoff, asked, timing.renewMinInterval)
        }
    }

    private companion object {
        /** What `POST /v1/remote/certificate` takes (DIRECT.md §5.2). */
        val PROOF_FIELDS = listOf("public_key", "role", "proof")
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun kotlinx.serialization.json.JsonObjectBuilder.putStrings(key: String, values: List<String>) =
        putJsonArray(key) { values.forEach { add(JsonPrimitive(it)) } }
}
