package com.bitlakelab.cavchat.account

/**
 * The Firebase user signed in on this device, as the account needs it. [providers] are the
 * identity providers linked to it (`google.com`, `apple.com`), empty when unknown.
 */
data class FirebaseUser(
    val uid: String,
    val email: String? = null,
    val name: String? = null,
    val photoUrl: String? = null,
    val providers: List<String> = emptyList(),
) {
    /** Linked to Sign in with Apple: deleting the account revokes its Apple tokens. */
    val signsInWithApple: Boolean get() = APPLE_PROVIDER in providers
}

/** Firebase's id of Sign in with Apple. */
const val APPLE_PROVIDER = "apple.com"

/**
 * The Firebase session of this device. In the app it is KMPAuth's ([KmpAuthSession]): the user
 * signs in with Google or Apple through the provider's own screens, and KMPAuth keeps the
 * Firebase tokens (the native SDKs on Android and iOS, Firebase's REST API on desktop). Tests
 * use a fake, or the REST custom-token sign-in.
 */
interface FirebaseSession {
    /** The signed-in user, or null. */
    fun currentUser(): FirebaseUser?

    /**
     * An ID token of the signed-in user, refreshed when it is about to expire (or always, with
     * [forceRefresh]). Throws [FirebaseSessionException]; `revoked` says the user can no longer
     * get one (deleted, disabled, signed out everywhere, or no user at all).
     */
    suspend fun idToken(forceRefresh: Boolean = false): String

    suspend fun signOut()
}

/** Why there is no ID token: [revoked] when signing in again is the only way back. */
class FirebaseSessionException(val revoked: Boolean, message: String, cause: Throwable? = null) : Exception(message, cause)
