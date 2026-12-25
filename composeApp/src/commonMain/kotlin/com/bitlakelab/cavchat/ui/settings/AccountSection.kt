package com.bitlakelab.cavchat.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Settings → Account: optional. Signed out it explains itself and offers Google and Apple;
 * signed in, who it is, where to manage devices, and deleting the account (what the app stores
 * ask of an app that creates accounts).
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
            is AccountState.SignedIn -> SignedIn(
                s.profile, onManage = { actions.openUrl(endpoints.manageUrl) }, onSignOut = account::signOut,
                onDelete = account::deleteAccount,
            )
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
private fun SignedIn(profile: AccountProfile, onManage: () -> Unit, onSignOut: () -> Unit, onDelete: suspend () -> String?) {
    var deleting by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        com.bitlakelab.cavchat.ui.account.Avatar(profile, 44)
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
    TextButton(
        onClick = { deleting = true }, modifier = Modifier.testTag("account-delete"),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) { Text("Delete account") }
    if (deleting) DeleteAccountDialog(onDelete, onDismiss = { deleting = false })
}

/**
 * Asks before deleting the account, says what goes and what stays, and shows why it failed; a
 * deleted account signs out, which closes the dialog with the section.
 */
@Composable
private fun DeleteAccountDialog(onDelete: suspend () -> String?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Delete your CavChat account?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("account-delete-dialog")) {
                Text(
                    "Your account, its devices and its sessions are deleted from CavChat at once, and you are signed out " +
                        "everywhere, CavCode included. This can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Your conversations, models and settings stay on this device, and CavChat keeps working without an account.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("account-delete-error"))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        val failure = onDelete()
                        busy = false
                        if (failure == null) onDismiss() else error = failure
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("account-delete-confirm"),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Delete account")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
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
