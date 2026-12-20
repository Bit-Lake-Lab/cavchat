package com.bitlakelab.cavchat.cavcode.local

import com.bitlakelab.cavchat.account.CloudApiException
import com.bitlakelab.cavchat.account.IssuedCertificate
import com.bitlakelab.cavchat.cavcode.testCertificate
import com.bitlakelab.cavchat.p2p.FakeEngineBackend
import com.bitlakelab.cavchat.p2p.MemoryStore
import com.bitlakelab.cavchat.p2p.P2pBackendFactory
import com.bitlakelab.cavchat.p2p.P2pEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** This device's certificate for local sessions (DIRECT.md §5.2). */
class LocalIdentityTest {
    /** Unix seconds when each test starts. */
    private val start = 1_766_100_000L

    private class Api(var exp: Long) : CertificateApi {
        val proofs = mutableListOf<String>()
        var failure: Exception? = null
        var revoked = listOf<String>()
        var revocationFetches = 0
        var dev = "dev_phone"

        /** How long the revocation list takes to come (virtual time). */
        var revocationsDelay = 0L

        override suspend fun issue(proof: String): IssuedCertificate {
            proofs += proof
            failure?.let { throw it }
            return IssuedCertificate(testCertificate(dev = dev, iat = exp - 7 * 24 * 3600, exp = exp), "2026-12-26T00:00:00Z", "disc-key")
        }

        override suspend fun revocations(): List<String> {
            revocationFetches++
            if (revocationsDelay > 0) delay(revocationsDelay)
            failure?.let { throw it }
            return revoked
        }
    }

    private class Rig(val identity: LocalIdentity, val backend: FakeEngineBackend, val api: Api, val store: MemoryStore)

    private fun TestScope.nowMs() = start * 1000 + testScheduler.currentTime

    private fun TestScope.rig(
        store: MemoryStore = MemoryStore(),
        api: Api = Api(exp = start + 7 * 24 * 3600),
        authorities: List<Authority> = TrustAnchors.PRODUCTION,
        session: String? = "ses_phone",
    ): Rig {
        val backend = FakeEngineBackend(backgroundScope)
        val engine = P2pEngine(P2pBackendFactory { backend }, MemoryStore(), backgroundScope, StandardTestDispatcher(testScheduler))
        val identity = LocalIdentity(engine, api, store, authorities, { session }, { nowMs() })
        return Rig(identity, backend, api, store)
    }

    @Test
    fun aCertificateIsRequestedWithTheEnginesProofAndStoredOnceTaken() = runTest {
        val r = rig()
        assertTrue(r.identity.ensure())

        val proof = r.backend.calls("cert_proof").single()
        assertEquals("ses_phone", proof["session_id"]!!.jsonPrimitive.content)
        // the body is the proof alone: the engine's reply without anything else in it
        val body = kotlinx.serialization.json.Json.parseToJsonElement(r.api.proofs.single()).jsonObject
        assertEquals(setOf("public_key", "role", "proof"), body.keys)
        assertEquals("proof-for-ses_phone", body["proof"]!!.jsonPrimitive.content)
        assertEquals("device-key", body["public_key"]!!.jsonPrimitive.content)
        assertEquals("client", body["role"]!!.jsonPrimitive.content)

        // the engine gets the pinned authorities (never the API's), and the discovery key
        val config = r.backend.calls("local_config").single()
        assertEquals(listOf("ca1"), config["authorities"]!!.jsonArray.map { it.jsonObject["kid"]!!.jsonPrimitive.content })
        assertEquals("disc-key", config["discovery_key"]!!.jsonPrimitive.content)

        val stored = assertNotNull(StoredCertificate.decode(r.store.value, r.backend.endpointId, nowMs()))
        assertEquals(r.backend.certificate, stored.certificate)
        assertEquals((start + 7 * 24 * 3600) * 1000, stored.expiresAt)
        assertEquals(LocalIdentityInfo("acct_1", "dev_phone", "ses_phone", start + 7 * 24 * 3600), r.identity.identity.value)
    }

    @Test
    fun theStoredCertificateIsUsedOfflineWithoutAskingTheApi() = runTest {
        val first = rig()
        first.identity.ensure()
        val store = MemoryStore(first.store.value)

        // a new run: the engine holds nothing; the store has this device key's certificate
        val r = rig(store = store)
        assertTrue(r.identity.ensure(request = false))
        assertTrue(r.api.proofs.isEmpty())
        assertEquals(first.backend.certificate, r.backend.certificate)
        // and with requests allowed, more than 3 days left asks for nothing either
        assertTrue(r.identity.ensure())
        assertTrue(r.api.proofs.isEmpty())
    }

    @Test
    fun aCertificateStoredForAnotherDeviceKeyIsNotUsed() = runTest {
        val other = StoredCertificate(endpointId = "e".repeat(64), certificate = testCertificate(), expiresAt = (start + 86_400) * 1000, discoveryKey = "k")
        val r = rig(store = MemoryStore(other.encode()))
        assertFalse(r.identity.ensure(request = false))
        assertNull(r.backend.certificate)
        assertTrue(r.identity.ensure())
        assertEquals(1, r.api.proofs.size)
    }

    @Test
    fun lessThanThreeDaysLeftRenews() = runTest {
        val r = rig(api = Api(exp = start + 2 * 24 * 3600))
        assertTrue(r.identity.ensure())
        assertEquals(1, r.api.proofs.size)

        // the renewal fails: the current one stays in use
        r.api.failure = Exception("offline")
        advanceTimeBy(LocalTiming().renewMinInterval + 1)
        assertTrue(r.identity.ensure())
        assertEquals(2, r.api.proofs.size)
        assertNotNull(r.backend.certificate)

        // and the next one is taken
        r.api.failure = null
        r.api.exp = start + 9 * 24 * 3600
        advanceTimeBy(LocalTiming().renewRetry * 2 + 1)
        assertTrue(r.identity.ensure())
        assertEquals(3, r.api.proofs.size)
        assertEquals(start + 9 * 24 * 3600, r.identity.identity.value?.exp)
    }

    @Test
    fun failuresBackOffAndHonourRetryAfter() = runTest {
        val r = rig()
        r.api.failure = CloudApiException(429, "rate_limited", "slow down", retryAfterSeconds = 900)
        assertFalse(r.identity.ensure())
        assertEquals(1, r.api.proofs.size)

        // Retry-After (15 min) beats the 2 min backoff
        advanceTimeBy(14 * 60_000L)
        assertFalse(r.identity.ensure())
        assertEquals(1, r.api.proofs.size)
        advanceTimeBy(60_001)
        r.api.failure = Exception("offline")
        assertFalse(r.identity.ensure())
        assertEquals(2, r.api.proofs.size)

        // then the backoff doubles: 4 min after the second failure in a row
        advanceTimeBy(3 * 60_000L)
        r.identity.ensure()
        assertEquals(2, r.api.proofs.size)
        advanceTimeBy(60_001)
        r.api.failure = null
        assertTrue(r.identity.ensure())
        assertEquals(3, r.api.proofs.size)
    }

    @Test
    fun aCertificateTheEngineRefusesIsNotStored() = runTest {
        val r = rig()
        r.backend.refuseCertificate = { "wrong authority" }
        assertFalse(r.identity.ensure())
        assertNull(r.store.value)
        assertNull(r.identity.identity.value)
    }

    @Test
    fun aStoredCertificateTheEngineNoLongerTakesIsDropped() = runTest {
        val first = rig()
        first.identity.ensure()
        val store = MemoryStore(first.store.value)
        val r = rig(store = store)
        r.backend.refuseCertificate = { "revoked" }
        assertFalse(r.identity.ensure(request = false))
        assertNull(store.value)
    }

    @Test
    fun signingOutForgetsTheCertificate() = runTest {
        val r = rig()
        r.identity.ensure()
        r.identity.clear()
        assertTrue(r.backend.calls("local_clear").isNotEmpty())
        assertNull(r.backend.certificate)
        assertNull(r.store.value)
        assertNull(r.identity.identity.value)
    }

    @Test
    fun withoutASessionNothingIsRequested() = runTest {
        val r = rig(session = null)
        assertFalse(r.identity.ensure())
        assertTrue(r.api.proofs.isEmpty())
    }

    @Test
    fun revocationsGoToTheEngineAndTheStore() = runTest {
        val r = rig()
        r.identity.ensure()
        r.api.revoked = listOf("ses_old")
        val fetchedAt = nowMs()
        assertEquals(RevocationFetch.Fetched, r.identity.refreshRevocations())
        assertEquals(listOf("ses_old"), r.backend.revoked)
        val stored = StoredCertificate.decode(r.store.value, r.backend.endpointId, nowMs())
        assertEquals(listOf("ses_old"), stored?.revoked)
        assertEquals(fetchedAt, stored?.revokedAt, "stored with when it was fetched")

        // offline: the last list stays
        r.api.failure = Exception("offline")
        assertEquals(RevocationFetch.Unreachable, r.identity.refreshRevocations())
        assertEquals(listOf("ses_old"), r.backend.revoked)
        // the account API answering with an error is not offline
        r.api.failure = CloudApiException(500, "internal", "boom")
        assertEquals(RevocationFetch.Refused, r.identity.refreshRevocations())

        // a new run configures the stored certificate with the stored list, and knows its age
        val again = rig(store = MemoryStore(r.store.value))
        again.identity.ensure(request = false)
        assertEquals(listOf("ses_old"), again.backend.calls("local_config").single()["revoked"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(RevocationCheck.Fresh, again.identity.checkRevocations(1_000), "fetched under a minute ago")
        assertEquals(0, again.api.revocationFetches)
        delay(LocalTiming().revocationsFresh)
        again.api.failure = Exception("offline")
        assertEquals(RevocationCheck.Stale(fetchedAt, RevocationFetch.Unreachable), again.identity.checkRevocations(1_000))
    }

    @Test
    fun aDialsListIsFreshForAMinuteThenFetchedAgain() = runTest {
        val r = rig()
        r.identity.ensure()
        assertEquals(RevocationCheck.Fresh, r.identity.checkRevocations(1_000))
        val fetches = r.api.revocationFetches
        delay(30_000)
        assertEquals(RevocationCheck.Fresh, r.identity.checkRevocations(1_000))
        assertEquals(fetches, r.api.revocationFetches, "fetched within the minute")
        delay(31_000)
        assertEquals(RevocationCheck.Fresh, r.identity.checkRevocations(1_000))
        assertEquals(fetches + 1, r.api.revocationFetches)

        // an account API that does not answer in time counts as out of reach
        val slow = rig(api = Api(exp = start + 7 * 24 * 3600).apply { revocationsDelay = 10_000 })
        slow.identity.ensure()
        assertEquals(RevocationCheck.Stale(null, RevocationFetch.Unreachable), slow.identity.checkRevocations(1_000))
    }

    @Test
    fun theTestAuthorityIsOnlyPinnedWhenAllowed() = runTest {
        assertEquals(listOf("ca1"), TrustAnchors.forBuild(trustTestAuthority = false).map { it.kid })
        assertEquals(listOf("ca1", "test1"), TrustAnchors.forBuild(trustTestAuthority = true).map { it.kid })

        val r = rig(authorities = TrustAnchors.forBuild(true))
        r.identity.ensure()
        assertEquals(listOf("ca1", "test1"), r.backend.calls("local_config").single()["authorities"]!!.jsonArray.map { it.jsonObject["kid"]!!.jsonPrimitive.content })
    }
}
