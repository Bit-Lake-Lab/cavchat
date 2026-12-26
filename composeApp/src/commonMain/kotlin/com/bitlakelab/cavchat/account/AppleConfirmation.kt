package com.bitlakelab.cavchat.account

import androidx.compose.runtime.Composable

/**
 * Asks the user to confirm with Apple (the system's Sign in with Apple sheet) and gives Apple's
 * fresh authorization code: what revoking the account's Apple tokens needs when it is deleted
 * (App Store Review Guideline 5.1.1(v)). The code lasts five minutes and serves once.
 *
 * Throws KMPAuthUserCancelledException when the user closes the sheet, KMPAuthNetworkException
 * when Apple can't be reached, anything else when Apple refuses.
 */
fun interface AppleConfirmation {
    suspend fun authorizationCode(): String
}

/**
 * Sign in with Apple's sheet where the app has it natively (iOS, where Apple accounts are made);
 * null elsewhere, where deleting an Apple account tells the user how to remove CavChat from their
 * Apple Account instead.
 */
@Composable
expect fun rememberAppleConfirmation(): AppleConfirmation?
