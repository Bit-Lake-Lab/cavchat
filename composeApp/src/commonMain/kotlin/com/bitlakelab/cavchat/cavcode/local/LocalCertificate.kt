package com.bitlakelab.cavchat.cavcode.local

import com.bitlakelab.cavchat.cavcode.remote.B64Url
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A certificate authority the engine trusts: [publicKey] is the 65-byte P-256 point, base64url. */
@Serializable
data class Authority(val kid: String, @SerialName("public_key") val publicKey: String)

/**
 * The certificate authorities of local sessions, pinned in the build (DIRECT.md §5.2 "Trust
 * anchors"). The account API's `authorities` are never trusted.
 */
object TrustAnchors {
    val PRODUCTION = listOf(
        Authority("ca1", "BG46ZqI8a1XQtZyy5DHTMTAdogKoyMlXQfdNM_qOPH6Pxks_dFi2Gsp95_B17YIO8oIQtIvlXO7NiKHDrY98KDs"),
    )

    /**
     * The test authority of the contract's vectors, whose private key is public: the fake account
     * APIs of development sign with it. Trusted only by debuggable builds pointed at another API
     * than CavChat's.
     */
    val TEST = Authority("test1", "BLUouG1SCNGi6nOyxnIoKDKZr7PwY3VnLncQfO62MM-CXLevfO5NiPemHfSQY0FGtm5R4wI1Fv-KMMiF9wrdMhU")

    fun forBuild(trustTestAuthority: Boolean): List<Authority> = if (trustTestAuthority) PRODUCTION + TEST else PRODUCTION
}

/** A certificate's payload (DIRECT.md §5.2): times in Unix seconds. */
@Serializable
data class CertificatePayload(
    val v: Int,
    val kid: String,
    val acct: String,
    val dev: String,
    val sid: String,
    val role: String,
    val key: String,
    val iat: Long,
    val exp: Long,
) {
    companion object {
        /** The payload of `<payload>.<signature>`, unverified (the engine verifies), or null. */
        fun of(certificate: String): CertificatePayload? = runCatching {
            val part = certificate.substringBefore('.').takeIf { it.isNotEmpty() && certificate.contains('.') } ?: return null
            LocalJson.decodeFromString(serializer(), B64Url.decode(part).decodeToString())
        }.getOrNull()
    }
}

/**
 * What the app keeps between runs in a secure store bound to the account session: the certificate
 * the engine took for the device key [endpointId], its discovery key and the last revocation list,
 * so local sessions keep working offline until it expires.
 */
@Serializable
data class StoredCertificate(
    val v: Int = 1,
    @SerialName("endpoint_id") val endpointId: String,
    val certificate: String,
    /** Unix milliseconds. */
    @SerialName("expires_at") val expiresAt: Long,
    @SerialName("discovery_key") val discoveryKey: String,
    val revoked: List<String> = emptyList(),
    /** When [revoked] was fetched, Unix milliseconds; 0: never. */
    @SerialName("revoked_at") val revokedAt: Long = 0,
) {
    fun encode(): String = LocalJson.encodeToString(serializer(), this)

    companion object {
        /** The stored certificate for [endpointId], unexpired at [now], if any. */
        fun decode(text: String?, endpointId: String, now: Long): StoredCertificate? {
            val stored = runCatching { LocalJson.decodeFromString(serializer(), text ?: return null) }.getOrNull() ?: return null
            return stored.takeIf { it.v == 1 && it.endpointId == endpointId && it.expiresAt > now }
        }
    }
}

internal val LocalJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
