package com.bitlakelab.cavchat.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuOpen
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.resources.app_icon
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.Navigator
import com.bitlakelab.cavchat.Route
import com.bitlakelab.cavchat.feature.chat.ChatRequest
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.ConversationSummary
import com.bitlakelab.cavchat.feature.chat.HistoryGroups
import com.bitlakelab.cavchat.feature.chat.nowMs
import com.bitlakelab.cavchat.platform.Os
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.tasks.TaskId
import com.bitlakelab.cavchat.tasks.Tasks
import com.bitlakelab.cavchat.ui.common.shortcutUsesMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** Every task's conversations, listed again whenever the store changes. */
@Composable
fun rememberChatHistory(store: ConversationStore): State<List<ConversationSummary>> =
    produceState(emptyList(), store) {
        store.changes.collect { value = withContext(Dispatchers.Default) { runCatching { store.listAll() }.getOrDefault(emptyList()) } }
    }

/** The screen a conversation opens in: AI Chat on the home screen, the others in their feature. */
fun routeForChat(taskId: String): Route = if (taskId == TaskId.LLM_CHAT) Route.Home else Route.Task(taskId)

@Composable
fun Sidebar(nav: Navigator, shell: ShellController, modifier: Modifier = Modifier) {
    val store = koinInject<ConversationStore>()
    val touch = koinInject<Platform>().os != Os.Desktop
    val history by rememberChatHistory(store)
    val current by store.sessions.current.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var moreTools by rememberSaveable { mutableStateOf(false) }
    val top = nav.backStack.lastOrNull()
    fun go(route: Route) { nav.showRoot(route); shell.closeDrawer() }
    fun openChat(s: ConversationSummary) {
        nav.showRoot(routeForChat(s.taskId))
        store.sessions.request(s.taskId, ChatRequest.Open(s.id))
        shell.closeDrawer()
    }
    var renaming by remember { mutableStateOf<ConversationSummary?>(null) }
    var deleting by remember { mutableStateOf<ConversationSummary?>(null) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier) {
    Column(Modifier.padding(horizontal = 8.dp).testTag("sidebar")) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppMark()
            Spacer(Modifier.width(10.dp))
            Text("CavChat", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (shell.wide) {
                IconButton(onClick = shell::toggleSidebar) { Icon(Icons.AutoMirrored.Outlined.MenuOpen, "Hide the sidebar") }
            }
        }
        SidebarRow(
            "New chat", Icons.Outlined.EditNote, selected = false,
            onClick = { newChat(nav, store); shell.closeDrawer() },
            trailing = if (touch) null else (if (shortcutUsesMeta) "⌘N" else "Ctrl+N"),
            modifier = Modifier.testTag("new-chat"),
        )
        SearchField(query, { query = it }, shell.searchRequests, hint = if (touch) null else (if (shortcutUsesMeta) "⌘K" else "Ctrl+K"))
        Spacer(Modifier.height(4.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
            if (query.isBlank()) {
                item(key = "explore-h") {
                    SectionLabel("Explore", onClick = { go(Route.Explore) })
                }
                val tools = ExploreItems.sidebar
                val shown = if (moreTools) tools else tools.take(4)
                items(shown, key = { "tool-" + it.id }) { t ->
                    SidebarRow(t.label, t.icon, selected = t.route == top && t.id != "voice", onClick = { go(t.route) }, compact = true)
                }
                item(key = "tools-more") {
                    SidebarRow(
                        if (moreTools) "Fewer tools" else "More tools",
                        if (moreTools) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        selected = false, onClick = { moreTools = !moreTools }, compact = true, muted = true,
                    )
                }
                item(key = "tools-all") {
                    SidebarRow("All tools", Icons.Outlined.GridView, selected = top == Route.Explore, onClick = { go(Route.Explore) }, compact = true, muted = true)
                }
                val groups = HistoryGroups.group(history, nowMs())
                if (groups.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            "Your chats will appear here.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                groups.forEach { g ->
                    item(key = "g-" + g.label) { SectionLabel(g.label) }
                    items(g.items, key = { "c-" + it.id }) { s ->
                        ChatRow(s, s.id == current, touch, { openChat(s) }, { renaming = s }, { store.sessions.setPinned(s, !s.pinned) }, { deleting = s })
                    }
                }
            } else {
                val found = HistoryGroups.search(history, query)
                item(key = "results") { SectionLabel(if (found.isEmpty()) "No chats match" else "Results") }
                items(found, key = { "r-" + it.id }) { s ->
                    ChatRow(s, s.id == current, touch, { openChat(s) }, { renaming = s }, { store.sessions.setPinned(s, !s.pinned) }, { deleting = s })
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(vertical = 6.dp)) {
            SidebarRow(
                "CavCode", Icons.Outlined.Terminal,
                selected = top == Route.CavCode || top is Route.CavCodeHost || top is Route.CavCodeSession,
                onClick = { go(Route.CavCode) }, modifier = Modifier.testTag("nav-cavcode"),
            )
            SidebarRow("Models", Icons.Outlined.Inventory2, selected = top is Route.Models, onClick = { go(Route.Models()) }, modifier = Modifier.testTag("nav-models"))
            SidebarRow("Settings", Icons.Outlined.Settings, selected = top == Route.Settings, onClick = { go(Route.Settings) }, modifier = Modifier.testTag("nav-settings"))
        }
    }
    }

    renaming?.let { s ->
        var title by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename chat") },
            text = {
                OutlinedTextField(
                    title, { title = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("rename-field")
                        .onPreviewKeyEvent { e -> if (e.key == Key.Enter) { store.sessions.rename(s, title); renaming = null; true } else false },
                )
            },
            confirmButton = { TextButton(onClick = { store.sessions.rename(s, title); renaming = null }, enabled = title.isNotBlank()) { Text("Rename") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete chat?") },
            text = { Text("“${s.title}” and its attachments will be deleted from this device.") },
            confirmButton = {
                TextButton(onClick = { store.sessions.delete(s); deleting = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** The app's icon, as on the home screen. */
@Composable
fun AppMark(size: Int = 28) {
    androidx.compose.foundation.Image(
        org.jetbrains.compose.resources.painterResource(Res.drawable.app_icon),
        contentDescription = null,
        modifier = Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.25f).dp)),
    )
}

@Composable
private fun SectionLabel(text: String, onClick: (() -> Unit)? = null) {
    val m = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp)
    Text(
        text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = (if (onClick != null) m.combinedClickable(onClick = onClick, role = Role.Button) else m).padding(horizontal = 12.dp),
    )
}

@Composable
fun SidebarRow(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    muted: Boolean = false,
    trailing: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }
    Row(
        modifier.fillMaxWidth().height(if (compact) 36.dp else 40.dp)
            .background(bg, RoundedCornerShape(10.dp))
            .hoverable(interaction)
            .combinedClickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        if (icon != null) Icon(icon, null, Modifier.size(if (compact) 18.dp else 20.dp), tint = tint)
        Spacer(Modifier.width(12.dp))
        Text(
            label, style = MaterialTheme.typography.bodyMedium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(
    s: ConversationSummary,
    selected: Boolean,
    touch: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menu by remember { mutableStateOf(false) }
    val bg = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        hovered || menu -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }
    val task = Tasks.byId(s.taskId)?.takeIf { it.id != TaskId.LLM_CHAT }
    Row(
        Modifier.fillMaxWidth().height(38.dp).background(bg, RoundedCornerShape(10.dp)).hoverable(interaction)
            .combinedClickable(
                interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                onClick = onOpen, onLongClick = { menu = true }, onLongClickLabel = "Chat options",
            )
            .padding(start = 12.dp, end = 2.dp)
            .testTag("chat-${s.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (s.pinned) {
            Icon(Icons.Outlined.PushPin, "Pinned", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
        }
        if (task != null) {
            Icon(task.icon, task.label, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
        }
        Text(s.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box {
            if (hovered || selected || menu || touch) {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.MoreHoriz, "Chat options", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Spacer(Modifier.size(32.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text(if (s.pinned) "Unpin" else "Pin") }, leadingIcon = { Icon(Icons.Outlined.PushPin, null) }, onClick = { menu = false; onPin() })
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, focusRequests: Int, hint: String?) {
    val focus = remember { FocusRequester() }
    // The field takes focus only when asked (a tap, ⌘K): the drawer gives focus to the first text
    // field inside it when it opens, which on a phone would pop the keyboard up every time.
    var allowFocus by remember { mutableStateOf(false) }
    LaunchedEffect(focusRequests) { if (focusRequests > 0) { allowFocus = true; runCatching { focus.requestFocus() } } }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(38.dp)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); allowFocus = true } },
    ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text("Search chats", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(
                    query, onQuery, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().focusProperties { canFocus = allowFocus }.focusRequester(focus)
                        .onFocusChanged { if (!it.isFocused && it.hasFocus.not()) allowFocus = false }.testTag("chat-search")
                        .onPreviewKeyEvent { e -> if (e.key == Key.Escape && query.isNotEmpty()) { onQuery(""); true } else false },
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Clear the search", Modifier.size(16.dp)) }
            } else if (hint != null) {
                Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}
