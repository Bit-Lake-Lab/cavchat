package com.bitlakelab.cavchat.account

import androidx.compose.runtime.Composable
import com.mmk.kmpauth.core.KMPAuth
import com.mmk.kmpauth.core.SignInState
import com.mmk.kmpauth.core.auth.KMPAuthUser
import com.mmk.kmpauth.google.google
import com.mmk.kmpauth.google.rememberGoogleAuthState

// Firebase itself comes from the bundled config (google-services.json, GoogleService-Info.plist).
internal actual fun configureSignIn() {
    KMPAuth.initialize { google(serverId = GOOGLE_WEB_CLIENT_ID) }
}

@Composable
actual fun rememberGoogleSignIn(onResult: (Result<KMPAuthUser>) -> Unit): SignInState =
    rememberGoogleAuthState(onResult = onResult)

actual val signInOpensBrowser: Boolean = false

/** Apple accounts are made on iOS; Android has no native Sign in with Apple sheet to confirm with. */
@Composable
actual fun rememberAppleConfirmation(): AppleConfirmation? = null
