package com.bitlakelab.cavchat.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.Navigator
import com.bitlakelab.cavchat.Route
import com.bitlakelab.cavchat.feature.chat.ChatRequest
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.platform.LocalWebPagesCovered
import com.bitlakelab.cavchat.tasks.TaskId
import com.bitlakelab.cavchat.ui.common.Shortcut
import com.bitlakelab.cavchat.ui.common.ShortcutHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Window widths from which the sidebar stays beside the content instead of sliding over it. */
val WideLayoutMinWidth = 840.dp

/** The app's frame: the sidebar beside the content on wide windows, a drawer on phones. */
@Stable
class ShellController internal constructor(
    val wide: Boolean,
    private val drawer: DrawerState,
    private val scope: CoroutineScope,
    private val open: MutableState<Boolean>,
) {
    /** On a wide window: the sidebar is shown (the user can fold it away). */
    val sidebarVisible: Boolean get() = wide && open.value

    /** Bumped to move the focus to the chat search. */
    var searchRequests by mutableIntStateOf(0)
        private set

    fun showSidebar() {
        if (wide) open.value = true else scope.launch { drawer.open() }
    }

    fun toggleSidebar() {
        if (wide) open.value = !open.value else scope.launch { if (drawer.isOpen) drawer.close() else drawer.open() }
    }

    /** After a pick in the drawer, on a phone. */
    fun closeDrawer() {
        if (!wide) scope.launch { drawer.close() }
    }

    fun openSearch() {
        showSidebar()
        searchRequests++
    }
}

val LocalShell = compositionLocalOf<ShellController?> { null }

/** Where a screen sits in the back stack: 0 is the chat home, 1 a screen picked in the sidebar, 2+ deeper. */
val LocalEntryDepth = compositionLocalOf { 0 }

/** Starts a new AI Chat on the home screen. */
fun newChat(nav: Navigator, store: ConversationStore) {
    nav.showRoot(Route.Home)
    store.sessions.request(TaskId.LLM_CHAT, ChatRequest.New)
}

@Composable
fun AppShell(nav: Navigator, content: @Composable () -> Unit) {
    val store = koinInject<ConversationStore>()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= WideLayoutMinWidth
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        val open = rememberSaveable { mutableStateOf(true) }
        val shell = remember(wide, drawer) { ShellController(wide, drawer, scope, open) }
        // the lowest-priority shortcuts: a screen that has its own "new chat" takes ⌘N first
        ShortcutHandler { k ->
            when (k) {
                Shortcut.NewChat -> { newChat(nav, store); shell.closeDrawer(); true }
                Shortcut.SearchChats -> { shell.openSearch(); true }
                Shortcut.Stop -> false
            }
        }
        CompositionLocalProvider(LocalShell provides shell) {
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    AnimatedVisibility(open.value, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
                        Row {
                            Sidebar(
                                nav, shell,
                                Modifier.width(272.dp).fillMaxHeight()
                                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
                            )
                            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                }
            } else {
                ModalNavigationDrawer(
                    drawerState = drawer,
                    // swipes stay with the content (chip rows, the scrapbook page); the drawer opens from the menu button
                    gesturesEnabled = drawer.isOpen,
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerState = drawer,
                            drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.width(304.dp),
                        ) { Sidebar(nav, shell, Modifier.fillMaxHeight()) }
                    },
                ) {
                    CompositionLocalProvider(LocalWebPagesCovered provides (drawer.isOpen || drawer.isAnimationRunning)) { content() }
                }
            }
        }
    }
}
