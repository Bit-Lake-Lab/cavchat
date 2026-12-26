package com.bitlakelab.cavchat.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mmk.kmpauth.apple.AppleUser
import com.mmk.kmpauth.apple.rememberAppleSignInState
import com.mmk.kmpauth.core.KMPAuth
import com.mmk.kmpauth.core.SignInState
import com.mmk.kmpauth.core.auth.KMPAuthUser
import com.mmk.kmpauth.google.google
import com.mmk.kmpauth.google.rememberGoogleAuthState
import kotlinx.coroutines.CompletableDeferred

// Firebase itself comes from the bundled config (google-services.json, GoogleService-Info.plist).
internal actual fun configureSignIn() {
    KMPAuth.initialize { google(serverId = GOOGLE_WEB_CLIENT_ID) }
}

@Composable
actual fun rememberGoogleSignIn(onResult: (Result<KMPAuthUser>) -> Unit): SignInState =
    rememberGoogleAuthState(onResult = onResult)

actual val signInOpensBrowser: Boolean = false

/**
 * Apple's native sheet through KMPAuth's Sign in with Apple state, which signs nobody in: its
 * result carries the fresh authorization code. It asks for no name or email (Apple shares them
 * only the first time anyway).
 */
@Composable
actual fun rememberAppleConfirmation(): AppleConfirmation? {
    val answers = remember { AppleAnswers() }
    val apple = rememberAppleSignInState(requestScopes = emptyList()) { answers.complete(it) }
    return remember(apple) {
        AppleConfirmation {
            val answer = answers.next()
            apple.launch()
            val user = answer.await().getOrThrow()
            user.authorizationCode?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("Apple gave no authorization code")
        }
    }
}

/** Where the answer of the sheet on screen goes. */
private class AppleAnswers {
    private var pending: CompletableDeferred<Result<AppleUser>>? = null

    fun next(): CompletableDeferred<Result<AppleUser>> = CompletableDeferred<Result<AppleUser>>().also { pending = it }

    fun complete(result: Result<AppleUser>) {
        pending?.complete(result)
        pending = null
    }
}
