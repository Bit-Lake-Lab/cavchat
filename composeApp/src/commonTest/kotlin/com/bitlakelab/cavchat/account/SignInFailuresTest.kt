package com.bitlakelab.cavchat.account

import com.mmk.kmpauth.core.auth.KMPAuthNetworkException
import com.mmk.kmpauth.core.auth.KMPAuthNoAccountAvailableException
import com.mmk.kmpauth.core.auth.KMPAuthUserCancelledException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the user reads when Google or Apple fails, and which token failures mean "signed out". */
class SignInFailuresTest {
    /** The native SDKs' name for a user who is gone (GitLive keeps it on every platform). */
    private class FirebaseAuthInvalidUserException(message: String) : Exception(message)

    @Test
    fun providerFailuresSayWhatToDo() {
        assertNull(signInFailureNotice(SignInProvider.Google, KMPAuthUserCancelledException("closed")))
        assertEquals(
            "Couldn't reach Google. Check your connection and try again.",
            signInFailureNotice(SignInProvider.Google, KMPAuthNetworkException("offline")),
        )
        assertTrue(signInFailureNotice(SignInProvider.Google, KMPAuthNoAccountAvailableException("none"))!!.startsWith("There is no Google account"))
        // Apple before its setup is done: a clear error, and the other way in
        assertEquals(
            "Signing in with Apple didn't work (The operation couldn't be completed). Try again, or continue with Google.",
            signInFailureNotice(SignInProvider.Apple, IllegalStateException("The operation couldn't be completed.\nmore detail")),
        )
        assertEquals(
            "Signing in with Apple didn't work (AuthorizationError 1000). Try again, or continue with Google.",
            signInFailureNotice(
                SignInProvider.Apple,
                IllegalStateException("The operation couldn’t be completed. (com.apple.AuthenticationServices.AuthorizationError error 1000.) (com.apple.AuthenticationServices.AuthorizationError 1000)"),
            ),
        )
        assertEquals(
            "Signing in with Apple isn't set up for CavChat yet. Continue with Google for now.",
            signInFailureNotice(
                SignInProvider.Apple,
                IllegalStateException("This operation is not allowed. This may be because the given sign-in provider is disabled for this Firebase project."),
            ),
        )
        assertEquals("Signing in with Google didn't work. Try again.", signInFailureNotice(SignInProvider.Google, IllegalStateException()))
        val long = signInFailureNotice(SignInProvider.Google, IllegalStateException("x".repeat(500)))!!
        assertTrue(long.length < 160, long)
    }

    @Test
    fun onlyAGoneUserIsARevocation() {
        assertTrue(KmpAuthSession.isRevocation(FirebaseAuthInvalidUserException("disabled")))
        assertTrue(KmpAuthSession.isRevocation(RuntimeException("wrapped", FirebaseAuthInvalidUserException("deleted"))))
        assertTrue(KmpAuthSession.isRevocation(IllegalStateException("Firebase token refresh failed: TOKEN_EXPIRED")))
        assertTrue(KmpAuthSession.isRevocation(IllegalStateException("Firebase token refresh failed: USER_NOT_FOUND")))
        assertTrue(KmpAuthSession.isRevocation(IllegalStateException("No signed-in user to get an ID token for")))
        assertFalse(KmpAuthSession.isRevocation(IllegalStateException("Firebase token refresh failed: UNKNOWN_ERROR")))
        assertFalse(KmpAuthSession.isRevocation(RuntimeException("Unable to resolve host securetoken.googleapis.com")))
    }
}
