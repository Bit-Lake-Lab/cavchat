package com.bitlakelab.cavchat.ui.cavcode

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.cavcode.RemoteHost
import com.bitlakelab.cavchat.cavcode.api.Project
import com.bitlakelab.cavchat.cavcode.api.SessionInfo
import com.bitlakelab.cavchat.cavcode.remote.ConnectionPath
import com.bitlakelab.cavchat.cavcode.remote.Reach
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import com.bitlakelab.cavchat.ui.account.SignInButtons
import com.bitlakelab.cavchat.ui.chat.ConversationMaxWidth
import com.bitlakelab.cavchat.ui.common.EmptyState
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.settings.Finishing
import com.bitlakelab.cavchat.ui.settings.Notice
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Instant

// ---------------------------------------------------------------------------------------------
// The account's computers
// ---------------------------------------------------------------------------------------------

@Composable
fun CavCodeHostsScreen(vm: CavCodeHostsViewModel, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val account by vm.accountState.collectAsStateWithLifecycle()
    val hosts by vm.hosts.collectAsStateWithLifecycle()
    val fingerprints by vm.fingerprints.collectAsStateWithLifecycle()
    var details by remember { mutableStateOf<RemoteHost?>(null) }
    Scaffold(
        topBar = {
            GalleryTopBar(
                "CavCode", subtitle = "Your computers", onBack = onBack,
                actions = {
                    if (account is AccountState.SignedIn) {
                        IconButton(onClick = vm::refresh, enabled = !hosts.loading, modifier = Modifier.testTag("cavcode-refresh")) {
                            Icon(Icons.Outlined.Refresh, "Refresh")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            when (val a = account) {
                is AccountState.SignedIn -> HostList(hosts.hosts, hosts.loading, hosts.loaded, hosts.error, onOpen, onDetails = { details = it }, onRefresh = vm::refresh)
                else -> SignInPanel(a, vm.account)
            }
        }
    }
    details?.let { h -> HostDetailsDialog(h, fingerprints[h.id], version = null, onDismiss = { details = null }) }
}

@Composable
private fun SignInPanel(state: AccountState, account: AccountManager) {
    Column(
        Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(24.dp).testTag("cavcode-signed-out"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(Icons.Outlined.Terminal, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
        Text("Work with CavCode from here", style = MaterialTheme.typography.headlineSmall)
        Text(
            "CavCode is the coding agent that runs on your computer, with local models. Turn remote on in CavCode, " +
                "sign in here with the same account, and follow and steer its sessions from this device.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (state) {
            is AccountState.SignedOut -> {
                state.notice?.let { Notice(it, onDismiss = account::dismissNotice) }
                SignInButtons(account, Modifier.testTag("cavcode-sign-in"))
            }
            AccountState.Finishing -> Finishing(onCancel = account::cancelSignIn)
            is AccountState.SignedIn -> Unit
        }
        Text(
            "Your code and conversations stay on your computer. The connection is end-to-end encrypted.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HostList(
    hosts: List<RemoteHost>,
    loading: Boolean,
    loaded: Boolean,
    error: String?,
    onOpen: (String) -> Unit,
    onDetails: (RemoteHost) -> Unit,
    onRefresh: () -> Unit,
) {
    when {
        hosts.isEmpty() && !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        hosts.isEmpty() && error != null -> EmptyState(Icons.Outlined.CloudOff, "Can't load your computers", error) {
            OutlinedButton(onClick = onRefresh) { Text("Try again") }
        }
        hosts.isEmpty() -> EmptyState(
            Icons.Outlined.Terminal, "No computers yet",
            "Turn remote on in CavCode on your computer, signed in with this same account. It shows up here while remote is on.",
            Modifier.testTag("cavcode-empty"),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.Start) {
                Command("In CavCode", "/remote")
                Command("In a project's folder", "cavcode remote on")
            }
            OutlinedButton(onClick = onRefresh, enabled = !loading) {
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                Text("Refresh", Modifier.padding(start = 8.dp))
            }
            Text("CavCode is based on opencode.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        else -> LazyColumn(
            Modifier.widthIn(max = ConversationMaxWidth).fillMaxSize().testTag("cavcode-hosts"),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (error != null) item { Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            items(hosts, key = { it.id }) { h -> HostCard(h, onClick = { onOpen(h.id) }, onDetails = { onDetails(h) }) }
            item {
                Text(
                    "Turn remote on in CavCode on another computer to see it here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun Command(where: String, command: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            SelectionContainer {
                Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun HostCard(h: RemoteHost, onClick: () -> Unit, onDetails: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("cavcode-host"),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                Icon(Icons.Outlined.Computer, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                OnlineDot(Modifier.align(Alignment.BottomEnd))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(h.name.ifBlank { h.deviceName ?: "Computer" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // a computer found only on this network has no platform or version yet
                listOfNotNull(h.platformLabel, h.appVersion?.let { "CavCode $it" }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val since = h.connectedSince?.let { "Online for ${onlineFor(it)}" }
                val here = "On this network".takeIf { h.nearby }
                Text(
                    listOfNotNull(here, h.project?.takeIf { it.isNotBlank() }?.let { "Last project: $it" }, since).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onDetails, modifier = Modifier.testTag("cavcode-host-details")) { Icon(Icons.Outlined.Info, "Details") }
        }
    }
}

@Composable
private fun OnlineDot(modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.size(12.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Surface(shape = RoundedCornerShape(50), color = Color.Online, modifier = Modifier.size(8.dp)) {}
        }
    }
}

private object Color {
    val Online = androidx.compose.ui.graphics.Color(0xFF3FB950)
}

@Composable
internal fun HostDetailsDialog(h: RemoteHost, fingerprint: String?, version: String?, onDismiss: () -> Unit, path: ConnectionPath? = null) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(h.name.ifBlank { "Computer" }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("cavcode-host-dialog")) {
                Detail("Device", h.deviceName ?: h.name)
                Detail("System", h.platformLabel)
                Detail("CavCode", version ?: h.appVersion ?: "—")
                h.project?.takeIf { it.isNotBlank() }?.let { Detail("Last project", it) }
                h.connectedSince?.let { Detail("Online for", onlineFor(it)) }
                path?.let { Detail("Connection", pathLabel(it)) }
                HorizontalDivider()
                Text("Key fingerprint", style = MaterialTheme.typography.labelLarge)
                SelectionContainer {
                    Text(
                        fingerprint ?: "—", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("cavcode-fingerprint"),
                    )
                }
                Text(
                    "CavCode shows the same fingerprint when you turn remote on. If they match, this connection goes to your computer and no one else can read it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun Detail(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(120.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------------------------------------------------------------------------------------------
// One computer
// ---------------------------------------------------------------------------------------------

@Composable
fun CavCodeHostScreen(vm: CavCodeHostViewModel, onOpenSession: (String) -> Unit, onBack: () -> Unit, onSignIn: () -> Unit = onBack) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val path by vm.path.collectAsStateWithLifecycle()
    var details by remember { mutableStateOf(false) }
    val connected = connection is RemoteState.Connected
    Scaffold(
        topBar = {
            GalleryTopBar(
                ui.host?.name?.ifBlank { null } ?: "Computer",
                subtitle = statusLine(connection, ui.version, path),
                onBack = onBack,
                actions = {
                    if (ui.host != null) IconButton(onClick = { details = true }, modifier = Modifier.testTag("cavcode-host-info")) { Icon(Icons.Outlined.Info, "Details") }
                },
            )
        },
        floatingActionButton = {
            if (connected && ui.project != null) {
                ExtendedFloatingActionButton(
                    onClick = { vm.newSession(onOpenSession) },
                    icon = { if (ui.creating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Outlined.Add, null) },
                    text = { Text("New session") },
                    modifier = Modifier.testTag("cavcode-new-session").semantics {
                        contentDescription = if (ui.creating) "Starting a new session" else "New session"
                    },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            if (ui.missing) {
                EmptyState(Icons.Outlined.CloudOff, "This computer is offline", "Remote is off in CavCode, or the computer is not connected. Turn remote on again to see it here.") {
                    OutlinedButton(onClick = onBack) { Text("Back to your computers") }
                }
                return@Column
            }
            ConnectionBanner(connection, onRetry = vm::retry, onBack = onBack, onSignIn = onSignIn)
            ui.error?.let { ErrorLine(it, onDismiss = vm::dismissError) }
            if (ui.projects.isNotEmpty()) {
                ProjectChips(ui.projects, ui.project, vm::selectProject)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                when {
                    ui.loading && ui.sessions.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (connection !is RemoteState.HostOffline && connection !is RemoteState.SignedOut) CircularProgressIndicator()
                    }
                    ui.projects.isEmpty() && connected -> EmptyState(
                        Icons.Outlined.Folder, "No projects yet",
                        "Run cavcode remote on in a project's folder, or open the folder with CavCode once; its projects show up here.",
                    )
                    ui.sessions.isEmpty() && connected -> EmptyState(
                        Icons.Outlined.Terminal, "No sessions in ${ui.project?.label ?: "this project"}",
                        "Start one here, or in CavCode on your computer.",
                        Modifier.testTag("cavcode-no-sessions"),
                    )
                    else -> SessionList(ui.sessions, ui.running, onOpenSession)
                }
            }
        }
    }
    if (details) ui.host?.let { HostDetailsDialog(it, ui.fingerprint, ui.version, onDismiss = { details = false }, path = path.takeIf { connected }) }
}

@Composable
private fun ProjectChips(projects: List<Project>, selected: Project?, onSelect: (Project) -> Unit) {
    Row(
        Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("cavcode-projects"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        projects.forEach { p ->
            FilterChip(
                selected = p.id == selected?.id, onClick = { onSelect(p) },
                label = { Text(p.label, maxLines = 1) },
                leadingIcon = { Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp)) },
            )
        }
    }
}

@Composable
private fun SessionList(sessions: List<SessionInfo>, running: Set<String>, onOpen: (String) -> Unit) {
    LazyColumn(
        Modifier.widthIn(max = ConversationMaxWidth).fillMaxSize().testTag("cavcode-sessions"),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 96.dp),
    ) {
        items(sessions, key = { it.id }) { s ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(s.id) }.padding(horizontal = 12.dp, vertical = 12.dp).testTag("cavcode-session"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.title?.takeIf { it.isNotBlank() } ?: "New session", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val updated = s.time.updated.takeIf { it > 0 } ?: s.time.created
                    Text(
                        listOfNotNull(updated.takeIf { it > 0 }?.let { "Updated ${ago(Instant.fromEpochMilliseconds(it))}" }, s.agent).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (s.id in running) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text("Working", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp))
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Shared
// ---------------------------------------------------------------------------------------------

/** The top bar's second line: where the connection stands, and which way it goes once connected. */
@Composable
internal fun statusLine(s: RemoteState, version: String?, path: ConnectionPath? = null): String = when (s) {
    RemoteState.Connecting -> "Connecting…"
    is RemoteState.Connected -> listOfNotNull(
        path?.let(::pathLabel) ?: "Connected",
        version?.takeIf { it.isNotBlank() }?.let { "CavCode $it" },
    ).joinToString(" · ")
    is RemoteState.Reconnecting -> "Reconnecting…"
    RemoteState.HostOffline -> "Offline"
    RemoteState.SignedOut -> "Signed out"
    RemoteState.Paused, RemoteState.Closed -> "Not connected"
}

/** How the app names a connection's path (cavchat-cloud docs/DIRECT.md §3.9). */
internal fun pathLabel(p: ConnectionPath): String = when (p) {
    ConnectionPath.Relay -> "Through CavChat"
    is ConnectionPath.Direct -> if (p.reach == Reach.ThisNetwork) "Direct · this network" else "Direct · internet"
    // a local session: on this network, without the relay or the internet (§5.4)
    ConnectionPath.Local -> "Local · offline"
}

/** A strip under the top bar when the connection is not up, with what the user can do. */
@Composable
internal fun ConnectionBanner(s: RemoteState, onRetry: () -> Unit, onBack: () -> Unit, onSignIn: () -> Unit) {
    val (text, action) = when (s) {
        is RemoteState.Reconnecting -> {
            var now by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
            LaunchedEffect(s) {
                while (true) {
                    now = Clock.System.now().toEpochMilliseconds()
                    delay(500)
                }
            }
            val secs = ((s.retryAt - now + 999) / 1000).coerceAtLeast(0)
            "${s.reason} Trying again${if (secs > 0) " in $secs s" else "…"}" to ("Retry now" to onRetry)
        }
        RemoteState.HostOffline -> "Your computer is offline, or remote is off in CavCode. Waiting for it to come back…" to ("Back" to onBack)
        RemoteState.SignedOut -> "Your CavChat session ended. Sign in again to reach your computer." to ("Sign in" to onSignIn)
        else -> return
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth().testTag("cavcode-banner")) {
        Row(
            Modifier.widthIn(max = ConversationMaxWidth).padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f))
            TextButton(onClick = action.second) { Text(action.first) }
        }
    }
}

@Composable
internal fun ErrorLine(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().testTag("cavcode-error")) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

/** "just now", "5 min ago", "3 h ago", "2 days ago". */
internal fun ago(t: Instant, now: Instant = Clock.System.now()): String {
    val s = (now - t).inWholeSeconds
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        s < 2 * 86_400 -> "yesterday"
        else -> "${s / 86_400} days ago"
    }
}

/** How long a computer has been online: "now", "5 min", "3 h", "2 days". */
internal fun onlineFor(t: Instant, now: Instant = Clock.System.now()): String {
    val s = (now - t).inWholeSeconds
    return when {
        s < 60 -> "less than a minute"
        s < 3600 -> "${s / 60} min"
        s < 86_400 -> "${s / 3600} h"
        s < 2 * 86_400 -> "1 day"
        else -> "${s / 86_400} days"
    }
}
