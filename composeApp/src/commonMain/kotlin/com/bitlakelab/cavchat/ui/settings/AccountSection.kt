package com.bitlakelab.cavchat.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.account.AccountEndpoints
import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountProfile
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.ui.account.SignInButtons
import com.bitlakelab.cavchat.ui.common.SectionHeader
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.isSuccess
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.koin.compose.koinInject

/**
 * Settings → Account: optional. Signed out it explains itself and offers Google and Apple;
 * signed in, who it is and where to manage devices.
 */
@Composable
fun AccountSection(
    account: AccountManager = koinInject(),
    endpoints: AccountEndpoints = koinInject(),
    actions: PlatformActions = koinInject(),
) {
    val state by account.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().testTag("account"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Account")
        when (val s = state) {
            is AccountState.SignedOut -> SignedOut(s, account)
            AccountState.Finishing -> Finishing(onCancel = account::cancelSignIn)
            is AccountState.SignedIn -> SignedIn(s.profile, onManage = { actions.openUrl(endpoints.manageUrl) }, onSignOut = account::signOut)
        }
    }
}

@Composable
private fun SignedOut(s: AccountState.SignedOut, account: AccountManager) {
    s.notice?.let { Notice(it, onDismiss = account::dismissNotice) }
    Text(
        "Optional. Your conversations never leave this device. Sign in to see and manage the devices where you use CavChat.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SignInButtons(account, Modifier.padding(top = 4.dp).testTag("account-sign-in"))
}

@Composable
internal fun Finishing(onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text("Signing in…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("account-finishing"))
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

@Composable
private fun SignedIn(profile: AccountProfile, onManage: () -> Unit, onSignOut: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(profile)
        Column(Modifier.weight(1f)) {
            Text(profile.name ?: profile.email ?: "Signed in", style = MaterialTheme.typography.titleMedium)
            if (profile.name != null && profile.email != null) {
                Text(profile.email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    Text(
        "Your conversations stay on this device; the account only knows where you use CavChat.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onManage) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
            Text("Manage devices and sessions", Modifier.padding(start = 8.dp))
        }
        TextButton(onClick = onSignOut, modifier = Modifier.testTag("account-sign-out")) { Text("Sign out") }
    }
}

@Composable
private fun Avatar(profile: AccountProfile, size: Int = 44) {
    val photo = rememberPhoto(profile.photoUrl)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(photo, null, Modifier.size(size.dp), contentScale = ContentScale.Crop)
        } else {
            Text(profile.initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** The account's picture, fetched once signed in; null (the initial shows) when it cannot be. */
@Composable
private fun rememberPhoto(url: String?): ImageBitmap? {
    val http = koinInject<HttpClient>()
    val photo by produceState<ImageBitmap?>(null, url) {
        value = url?.takeIf { it.startsWith("https://") }?.let { u ->
            runCatching {
                val r = http.get(u)
                if (r.status.isSuccess()) r.readRawBytes().decodeToImageBitmap() else null
            }.getOrNull()
        }
    }
    return photo
}

@Composable
internal fun Notice(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(
                text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp).testTag("account-notice"),
            )
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Dismiss", tint = MaterialTheme.colorScheme.onSecondaryContainer) }
        }
    }
}
