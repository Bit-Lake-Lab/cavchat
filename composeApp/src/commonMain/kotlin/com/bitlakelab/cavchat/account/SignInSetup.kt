package com.bitlakelab.cavchat.account

import androidx.compose.runtime.Composable
import com.mmk.kmpauth.core.SignInState
import com.mmk.kmpauth.core.auth.KMPAuthUser

/** The Firebase project's web client: what Google sign-in asks an ID token for. */
const val GOOGLE_WEB_CLIENT_ID = "69703539012-267mhookqq0kp0h1lbur25ee474ce8tb.apps.googleusercontent.com"

/** KMPAuth's setup for this platform. Use [ensureSignInConfigured]. */
internal expect fun configureSignIn()

private var signInConfigured = false

/** Sets KMPAuth up once per process, before anything signs in or asks for the user. */
fun ensureSignInConfigured() {
    if (signInConfigured) return
    signInConfigured = true
    configureSignIn()
}

/**
 * Google sign-in on this platform: the system's account picker on Android (Credential
 * Manager) and Google's sheet on iOS; on desktop the browser, through Firebase's own page.
 */
@Composable
expect fun rememberGoogleSignIn(onResult: (Result<KMPAuthUser>) -> Unit): SignInState

/** Whether signing in goes on in the browser (desktop) rather than over the app. */
expect val signInOpensBrowser: Boolean
