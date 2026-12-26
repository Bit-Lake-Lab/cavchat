package com.bitlakelab.cavchat.account

import com.mmk.kmpauth.core.KMPAuth
import com.mmk.kmpauth.core.auth.KMPAuthNetworkException
import com.mmk.kmpauth.core.auth.KMPAuthNoAccountAvailableException
import com.mmk.kmpauth.core.auth.KMPAuthProviderUnavailableException
import com.mmk.kmpauth.core.auth.KMPAuthUser
import com.mmk.kmpauth.core.auth.KMPAuthUserCancelledException
import com.mmk.kmpauth.core.auth.KMPAuthUserCollisionException

/** The Firebase session KMPAuth keeps (Google and Apple through Firebase). */
object KmpAuthSession : FirebaseSession {
    override fun currentUser(): FirebaseUser? = runCatching { KMPAuth.currentUser() }.getOrNull()?.toFirebaseUser()

    override suspend fun idToken(forceRefresh: Boolean): String =
        KMPAuth.currentUserIdToken(forceRefresh).getOrElse { e ->
            throw FirebaseSessionException(revoked = isRevocation(e), message = e.message ?: "No ID token", cause = e)
        }

    override suspend fun signOut() {
        KMPAuth.signOut()
    }

    /**
     * Whether a failed ID token means the user is gone for good: deleted, disabled, the refresh
     * token revoked ("sign out everywhere"), or nobody signed in. The native SDKs say so with
     * FirebaseAuthInvalidUserException; desktop (Firebase's REST API) with the error's reason.
     */
    internal fun isRevocation(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(6).any { t ->
        t::class.simpleName == "FirebaseAuthInvalidUserException" ||
            REVOKED_REASONS.any { it in t.message.orEmpty() } ||
            t.message.orEmpty().startsWith("No signed-in user")
    }

    private val REVOKED_REASONS = listOf("INVALID_REFRESH_TOKEN", "USER_NOT_FOUND", "TOKEN_EXPIRED", "USER_DISABLED")
}

/**
 * KMPAuth's user as the account needs it. Its providers come from the user's linked identities
 * (the native SDKs' provider data, the desktop's lookup); a session kept without them falls back
 * to the provider it signed in with.
 */
internal fun KMPAuthUser.toFirebaseUser() = FirebaseUser(
    uid, email, displayName, photoUrl,
    providers = providerIds.filter { it.isNotBlank() }.ifEmpty { listOfNotNull(providerId?.takeIf { it.isNotBlank() }) },
)

/** The two ways in. */
enum class SignInProvider(val label: String) { Google("Google"), Apple("Apple") }

/** What to tell the user when the provider's sign-in failed; null when they cancelled it. */
fun signInFailureNotice(provider: SignInProvider, e: Throwable): String? = when {
    e is KMPAuthUserCancelledException -> null
    e is KMPAuthNetworkException -> "Couldn't reach ${provider.label}. Check your connection and try again."
    e is KMPAuthNoAccountAvailableException -> "There is no Google account on this device. Add one in the system settings, then try again."
    e is KMPAuthProviderUnavailableException -> "Signing in with ${provider.label} isn't available on this device."
    e is KMPAuthUserCollisionException -> "Your email already has a CavChat account that signs in another way. Use that one."
    // Firebase: the provider is off or not set up for the project (Apple, until it is)
    NOT_SET_UP.any { it in e.message.orEmpty() } ->
        "Signing in with ${provider.label} isn't set up for CavChat yet." +
            (if (provider == SignInProvider.Apple) " Continue with Google for now." else "")
    else -> {
        val detail = failureDetail(e.message)
        "Signing in with ${provider.label} didn't work" + (detail?.let { " ($it)" } ?: "") + ". Try again" +
            (if (provider == SignInProvider.Apple) ", or continue with Google." else ".")
    }
}

/**
 * The short part of a failure's message: "AuthorizationError 1000" out of the system's
 * "The operation couldn't be completed. (com.apple.AuthenticationServices.AuthorizationError
 * error 1000.)", or its first sentence, cut to 100 characters.
 */
internal fun failureDetail(message: String?): String? {
    val m = message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    Regex("""([A-Za-z]+Error) error (-?\d+)""").find(m)?.let { return "${it.groupValues[1]} ${it.groupValues[2]}" }
    val line = m.lineSequence().first().trim()
    val sentence = line.substringBefore(". ").removeSuffix(".")
    return if (sentence.length <= 100) sentence else sentence.take(99).trimEnd() + "…"
}

/** How Firebase says a provider is disabled or missing its setup. */
private val NOT_SET_UP = listOf("OPERATION_NOT_ALLOWED", "operation-not-allowed", "operation is not allowed")
