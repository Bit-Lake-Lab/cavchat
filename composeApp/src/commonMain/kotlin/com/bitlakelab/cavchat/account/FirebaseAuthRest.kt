package com.bitlakelab.cavchat.account

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.ContentType
import io.ktor.http.Parameters
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable

/** An ID token, the refresh token that renews it, and how long the ID token lasts. */
data class FirebaseTokens(val idToken: String, val refreshToken: String, val expiresInSeconds: Long, val uid: String? = null)

data class FirebaseProfile(
    val uid: String?,
    val email: String?,
    val name: String?,
    val photoUrl: String?,
    /** The linked identity providers (`google.com`, `apple.com`). */
    val providers: List<String> = emptyList(),
)

/**
 * A refusal from Firebase Authentication; [reason] is the error's first word
 * (`INVALID_REFRESH_TOKEN`, `USER_NOT_FOUND`, `TOKEN_EXPIRED`, ...).
 */
class FirebaseAuthException(val status: Int, val reason: String) : Exception("Firebase Authentication: $reason")

@Serializable
private data class CustomTokenRequest(val token: String, val returnSecureToken: Boolean = true)

@Serializable
private data class CustomTokenResponse(val idToken: String, val refreshToken: String, val expiresIn: String = "3600")

@Serializable
private data class RefreshResponse(
    val id_token: String,
    val refresh_token: String,
    val expires_in: String = "3600",
    val user_id: String? = null,
)

@Serializable
private data class LookupRequest(val idToken: String)

@Serializable
private data class LookupResponse(val users: List<LookupUser> = emptyList())

@Serializable
private data class LookupUser(
    val localId: String? = null,
    val email: String? = null,
    val displayName: String? = null,
    val photoUrl: String? = null,
    val providerUserInfo: List<LookupProvider> = emptyList(),
)

@Serializable
private data class LookupProvider(val providerId: String? = null)

/**
 * Identity Platform's `accounts:revokeToken`: [token] is what the provider gave, of [tokenType]
 * (`CODE` for an authorization code), [idToken] the signed-in user's.
 */
@Serializable
private data class RevokeTokenRequest(val idToken: String, val providerId: String, val tokenType: String, val token: String)

@Serializable
private data class FirebaseErrorBody(val error: FirebaseErrorDetail? = null)

@Serializable
private data class FirebaseErrorDetail(val message: String = "")

/**
 * Firebase Authentication over REST (Identity Toolkit and Secure Token), with the platform's
 * public API key. The app signs in through KMPAuth ([KmpAuthSession]); this is what ends a
 * sign-in kept by an earlier version (the device link, which held its own tokens), what revokes
 * the Apple tokens of an account being deleted, and the custom-token sign-in the tests use.
 * [extraHeaders] are what the key's app restriction checks (Android package and certificate,
 * iOS bundle id).
 */
class FirebaseAuthRest(
    private val http: HttpClient,
    private val apiKey: String,
    identityToolkitUrl: String = AccountEndpoints.IDENTITY_TOOLKIT,
    secureTokenUrl: String = AccountEndpoints.SECURE_TOKEN,
    private val extraHeaders: Map<String, String> = emptyMap(),
) {
    private val identityToolkit = identityToolkitUrl.trimEnd('/')
    private val secureToken = secureTokenUrl.trimEnd('/')

    suspend fun signInWithCustomToken(customToken: String): FirebaseTokens {
        val text = check(
            http.post("$identityToolkit/v1/accounts:signInWithCustomToken?key=$apiKey") {
                extraHeaders.forEach { (k, v) -> header(k, v) }
                setBody(TextContent(AccountJson.encodeToString(CustomTokenRequest.serializer(), CustomTokenRequest(customToken)), ContentType.Application.Json))
            },
        )
        val r = AccountJson.decodeFromString(CustomTokenResponse.serializer(), text)
        return FirebaseTokens(r.idToken, r.refreshToken, r.expiresIn.toLongOrNull() ?: 3600, Jwt.subject(r.idToken))
    }

    suspend fun refresh(refreshToken: String): FirebaseTokens {
        val text = check(
            http.post("$secureToken/v1/token?key=$apiKey") {
                extraHeaders.forEach { (k, v) -> header(k, v) }
                setBody(FormDataContent(Parameters.build {
                    append("grant_type", "refresh_token")
                    append("refresh_token", refreshToken)
                }))
            },
        )
        val r = AccountJson.decodeFromString(RefreshResponse.serializer(), text)
        return FirebaseTokens(r.id_token, r.refresh_token, r.expires_in.toLongOrNull() ?: 3600, r.user_id)
    }

    suspend fun lookup(idToken: String): FirebaseProfile? {
        val text = check(
            http.post("$identityToolkit/v1/accounts:lookup?key=$apiKey") {
                extraHeaders.forEach { (k, v) -> header(k, v) }
                setBody(TextContent(AccountJson.encodeToString(LookupRequest.serializer(), LookupRequest(idToken)), ContentType.Application.Json))
            },
        )
        val u = AccountJson.decodeFromString(LookupResponse.serializer(), text).users.firstOrNull() ?: return null
        return FirebaseProfile(u.localId, u.email, u.displayName, u.photoUrl, u.providerUserInfo.mapNotNull { it.providerId })
    }

    /**
     * Revokes the user's Sign in with Apple tokens (App Store Review Guideline 5.1.1(v)), before
     * the account is deleted: Firebase exchanges [authorizationCode], fresh from Apple's sheet,
     * for the user's Apple tokens with the key set up in its Apple provider, then revokes them
     * with Apple. [idToken] is the signed-in user's, who must be linked to Apple. Throws
     * [FirebaseAuthException] when Firebase or Apple refuse; neither value is ever logged.
     */
    suspend fun revokeAppleToken(idToken: String, authorizationCode: String) {
        val body = RevokeTokenRequest(idToken = idToken, providerId = APPLE_PROVIDER, tokenType = "CODE", token = authorizationCode)
        check(
            http.post("$identityToolkit/v2/accounts:revokeToken?key=$apiKey") {
                extraHeaders.forEach { (k, v) -> header(k, v) }
                setBody(TextContent(AccountJson.encodeToString(RevokeTokenRequest.serializer(), body), ContentType.Application.Json))
            },
        )
    }

    private suspend fun check(response: HttpResponse): String {
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val message = runCatching { AccountJson.decodeFromString(FirebaseErrorBody.serializer(), text).error?.message }.getOrNull().orEmpty()
            val reason = message.substringBefore(' ').substringBefore(':').ifBlank { "HTTP_${response.status.value}" }
            throw FirebaseAuthException(response.status.value, reason)
        }
        return text
    }
}

/** Reads a JWT's `sub` without checking it: only to know the uid the server already vouched for. */
internal object Jwt {
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    fun subject(token: String): String? = runCatching {
        val payload = token.split('.')[1]
        val bytes = kotlin.io.encoding.Base64.UrlSafe
            .withPadding(kotlin.io.encoding.Base64.PaddingOption.ABSENT_OPTIONAL)
            .decode(payload)
        val obj = AccountJson.parseToJsonElement(bytes.decodeToString()) as kotlinx.serialization.json.JsonObject
        (obj["sub"] as? kotlinx.serialization.json.JsonPrimitive)?.content
    }.getOrNull()
}
