package com.bitlakelab.cavchat.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.account.AccountEndpoints
import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.platform.PlatformActions
import org.koin.compose.koinInject

/**
 * The account, at the foot of the sidebar. Signed out: "Sign in", and a menu with sign in (Google
 * or Apple), Settings and "Report a problem". Signed in: the user's picture and name, and a menu
 * with Settings, "Report a problem", the account's devices and sign out.
 */
@Composable
fun AccountRow(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** The screen shown beside the menu, for a report opened from it. */
    screen: String = "chat",
    account: AccountManager = koinInject(),
    endpoints: AccountEndpoints = koinInject(),
    actions: PlatformActions = koinInject(),
) {
    val state by account.state.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var signIn by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val s = state
    val profile = (s as? AccountState.SignedIn)?.profile
    val title = when (s) {
        is AccountState.SignedIn -> profile?.name ?: profile?.email ?: "Signed in"
        AccountState.Finishing -> "Signing in…"
        is AccountState.SignedOut -> "Sign in"
    }
    val subtitle = when (s) {
        is AccountState.SignedIn -> profile?.email?.takeIf { profile.name != null }
        AccountState.Finishing -> null
        is AccountState.SignedOut -> "Account and settings"
    }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().height(52.dp)
                .background(if (hovered || menu) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent, RoundedCornerShape(12.dp))
                .hoverable(interaction)
                .combinedClickable(
                    interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                    role = Role.Button, onClickLabel = "Account menu", onClick = { menu = true },
                )
                .padding(horizontal = 10.dp)
                .semantics { contentDescription = "Account: $title" }
                .testTag("account-row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (s == AccountState.Finishing) {
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            } else {
                Avatar(profile, 32)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(Icons.Outlined.UnfoldMore, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.widthIn(min = 240.dp).testTag("account-menu")) {
            if (profile != null) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(profile, 36)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.widthIn(max = 220.dp)) {
                        Text(profile.name ?: profile.email ?: "Signed in", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (profile.name != null && profile.email != null) {
                            Text(profile.email, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
            }
            when (s) {
                is AccountState.SignedOut -> DropdownMenuItem(
                    text = { Text("Sign in") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Login, null) },
                    onClick = { menu = false; account.dismissNotice(); signIn = true }, modifier = Modifier.testTag("account-menu-sign-in"),
                )
                AccountState.Finishing -> DropdownMenuItem(
                    text = { Text("Cancel signing in") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Logout, null) },
                    onClick = { menu = false; account.cancelSignIn() },
                )
                is AccountState.SignedIn -> Unit
            }
            DropdownMenuItem(
                text = { Text("Settings") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                onClick = { menu = false; onOpenSettings() }, modifier = Modifier.testTag("account-menu-settings"),
            )
            com.bitlakelab.cavchat.ui.support.ReportProblemMenuItem(
                screen = "account_menu/$screen", onOpened = { menu = false }, tag = "account-menu-report-problem",
            )
            if (s is AccountState.SignedIn) {
                DropdownMenuItem(
                    text = { Text("Devices and sessions") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                    onClick = { menu = false; actions.openUrl(endpoints.manageUrl) },
                )
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = { Text("Sign out") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Logout, null) },
                    onClick = { menu = false; account.signOut() }, modifier = Modifier.testTag("account-menu-sign-out"),
                )
            }
        }
    }
    if (signIn) SignInDialog(account, state) { signIn = false }
}

/** Sign in with Google or Apple; closes by itself once signed in. */
@Composable
fun SignInDialog(account: AccountManager, state: AccountState, onDismiss: () -> Unit) {
    LaunchedEffect(state) { if (state is AccountState.SignedIn) onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { com.bitlakelab.cavchat.ui.shell.AppMark(36) },
        title = { Text("Sign in to CavChat") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("sign-in-dialog")) {
                Text(
                    "Optional. Your conversations never leave this device. Signing in lets you see the devices where you " +
                        "use CavChat and work with CavCode on your computers.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                (state as? AccountState.SignedOut)?.notice?.let { com.bitlakelab.cavchat.ui.settings.Notice(it, onDismiss = account::dismissNotice) }
                if (state == AccountState.Finishing) {
                    com.bitlakelab.cavchat.ui.settings.Finishing(onCancel = account::cancelSignIn)
                } else {
                    SignInButtons(account, Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}
