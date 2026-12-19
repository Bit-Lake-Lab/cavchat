package com.bitlakelab.cavchat.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.SignInProvider
import com.bitlakelab.cavchat.account.rememberGoogleSignIn
import com.bitlakelab.cavchat.account.signInFailureNotice
import com.bitlakelab.cavchat.account.signInOpensBrowser
import com.mmk.kmpauth.apple.rememberAppleAuthState
import com.mmk.kmpauth.core.auth.KMPAuthUser
import com.mmk.kmpauth.uihelper.apple.AppleButtonMode
import com.mmk.kmpauth.uihelper.apple.AppleSignInButton
import com.mmk.kmpauth.uihelper.google.GoogleButtonMode
import com.mmk.kmpauth.uihelper.google.GoogleSignInButton

/**
 * "Continue with Google" and "Continue with Apple", in each brand's style. The provider's own
 * screens do the signing in (KMPAuth); then [account] opens this device's CavChat session.
 */
@Composable
fun SignInButtons(account: AccountManager, modifier: Modifier = Modifier) {
    // A new attempt drops the running one: its flow is cancelled (on desktop, the page in
    // the browser stops answering).
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt) {
        fun done(provider: SignInProvider): (Result<KMPAuthUser>) -> Unit = { r ->
            r.fold(
                onSuccess = { account.providerSignedIn() },
                onFailure = { account.providerFailed(signInFailureNotice(provider, it)) },
            )
        }
        val google = rememberGoogleSignIn(done(SignInProvider.Google))
        val apple = rememberAppleAuthState(onResult = done(SignInProvider.Apple))
        val waiting = google.isInProgress || apple.isInProgress
        val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        Column(modifier.widthIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Apple sizes its title from the height (43 %); Google's matches it side by side.
            GoogleSignInButton(
                modifier = Modifier.fillMaxWidth().height(40.dp).testTag("account-google"),
                mode = if (dark) GoogleButtonMode.Dark else GoogleButtonMode.Light,
                text = "Continue with Google",
                fontSize = 17.sp,
            ) { if (!waiting) { account.dismissNotice(); google.launch() } }
            AppleSignInButton(
                modifier = Modifier.fillMaxWidth().height(40.dp).testTag("account-apple"),
                mode = if (dark) AppleButtonMode.White else AppleButtonMode.Black,
                text = "Continue with Apple",
            ) { if (!waiting) { account.dismissNotice(); apple.launch() } }
            if (waiting) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        if (signInOpensBrowser) "Finish signing in in your browser…" else "Signing in…",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("account-cancel")) { Text("Cancel") }
                }
            }
        }
    }
}
