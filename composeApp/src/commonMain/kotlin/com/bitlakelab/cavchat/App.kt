package com.bitlakelab.cavchat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.bitlakelab.cavchat.ui.common.Shortcuts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.ui.chat.ChatScreen
import com.bitlakelab.cavchat.ui.shell.AppShell
import com.bitlakelab.cavchat.ui.shell.LocalEntryDepth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import com.bitlakelab.cavchat.ui.settings.SettingsScreen
import com.bitlakelab.cavchat.ui.theme.CavChatTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Where the app starts: a route other than Home when launched for one screen (deep links, scripts). */
class Navigator(start: List<Route> = listOf(Route.Home)) {
    val backStack = mutableStateListOf<Route>().apply { addAll(start) }

    fun go(route: Route) {
        backStack.add(route)
    }

    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    fun replaceAll(route: Route) {
        backStack.clear(); backStack.add(route)
    }

    /**
     * Shows [route] as picked in the sidebar: the chat home alone, or the home with [route] over
     * it. Screens already in place (the home) keep their state.
     */
    fun showRoot(route: Route) {
        val target = if (route == Route.Home) listOf(Route.Home) else listOf(Route.Home, route)
        var same = 0
        while (same < backStack.size && same < target.size && backStack[same] == target[same]) same++
        while (backStack.size > same) backStack.removeAt(backStack.lastIndex)
        for (i in same until target.size) backStack.add(target[i])
    }
}

@Composable
fun App(navigator: Navigator = remember { Navigator(Routes.backStack(org.koin.mp.KoinPlatform.getKoin().get<LaunchRequests>().options.route)) }) {
    val settingsRepo = koinInject<SettingsRepository>()
    val settings by settingsRepo.settings.collectAsStateWithLifecycle()
    // signed in only: the session's heartbeat at start and on return, at most every ten minutes
    val account = koinInject<com.bitlakelab.cavchat.account.AccountManager>()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { account.onForeground() }
    // CavCode remote sessions close their channels in the background on phones, and reconnect on return
    val cavcode = koinInject<com.bitlakelab.cavchat.cavcode.CavCodeRemote>()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { cavcode.onForeground() }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { cavcode.onBackground() }
    CavChatTheme(settings.theme) {
        // shortcuts from a keyboard attached to a phone or tablet (the desktop window takes them first)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).onPreviewKeyEvent(Shortcuts::dispatch)) {
            AppShell(navigator) {
                NavDisplay(
                    backStack = navigator.backStack,
                    onBack = { navigator.back() },
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
                    entryProvider = { route ->
                        NavEntry(route) {
                            CompositionLocalProvider(LocalEntryDepth provides navigator.backStack.indexOf(route).coerceAtLeast(0)) {
                                Screen(route, navigator)
                            }
                        }
                    },
                )
            }
            // "Report a problem", over whatever screen asked for it
            com.bitlakelab.cavchat.ui.support.ReportProblemHost()
        }
    }
}

@Composable
private fun Screen(route: Route, nav: Navigator) {
    when (route) {
        // the chat is the home screen, as in the big chat apps
        Route.Home -> ChatScreen(
            koinViewModel(key = "home-chat") {
                parametersOf(ChatFeatures.aiChat, org.koin.mp.KoinPlatform.getKoin().get<LaunchRequests>().options.model)
            },
            nav::back,
            onManageSkills = { nav.showRoot(Route.Settings); nav.go(Route.Skills) },
        )
        Route.Settings -> SettingsScreen(vm = koinViewModel(), onBack = nav::back, onOpenSkills = { nav.go(Route.Skills) })
        Route.Skills -> com.bitlakelab.cavchat.ui.settings.SkillsScreen(vm = koinViewModel(), onBack = nav::back)
        Route.CavCode -> com.bitlakelab.cavchat.ui.cavcode.CavCodeHostsScreen(
            vm = koinViewModel(),
            onOpen = { nav.go(Route.CavCodeHost(it)) },
            onBack = nav::back,
        )
        is Route.CavCodeHost -> com.bitlakelab.cavchat.ui.cavcode.CavCodeHostScreen(
            vm = koinViewModel(key = "cavcode-host:${route.hostId}") { parametersOf(route.hostId) },
            onOpenSession = { nav.go(Route.CavCodeSession(route.hostId, it)) },
            onBack = nav::back,
            onSignIn = { nav.showRoot(Route.CavCode) },
        )
        is Route.CavCodeSession -> com.bitlakelab.cavchat.ui.cavcode.CavCodeSessionScreen(
            vm = koinViewModel(key = "cavcode-session:${route.hostId}:${route.sessionId}") { parametersOf(route.hostId, route.sessionId) },
            onBack = nav::back,
            onSignIn = { nav.showRoot(Route.CavCode) },
        )
        // the tools live as long as the app (a conversion goes on elsewhere): no view models
        Route.Tools -> com.bitlakelab.cavchat.ui.tools.ToolsScreen(
            support = org.koin.mp.KoinPlatform.getKoin().getOrNull<com.bitlakelab.cavchat.tools.ToolsSupport>(),
            onOpenConverter = { nav.go(Route.Converter) },
            onOpenEsp32 = { nav.go(Route.Esp32) },
            onBack = nav::back,
        )
        Route.Converter -> {
            val support = org.koin.mp.KoinPlatform.getKoin().getOrNull<com.bitlakelab.cavchat.tools.ToolsSupport>()
            val converter = support?.converter
            // without a converter (a phone, a build without CAVS Mesh) the Tools page says why
            if (converter != null) com.bitlakelab.cavchat.ui.tools.ConverterScreen(converter, onBack = nav::back)
            else com.bitlakelab.cavchat.ui.tools.ToolsScreen(support, onOpenConverter = {}, onOpenEsp32 = {}, onBack = nav::back)
        }
        Route.Esp32 -> {
            val support = org.koin.mp.KoinPlatform.getKoin().getOrNull<com.bitlakelab.cavchat.tools.ToolsSupport>()
            val esp32 = support?.esp32
            // without the ESP32 tool (a phone, a build that does not carry it) the Tools page says why
            if (esp32 != null) com.bitlakelab.cavchat.ui.tools.Esp32Screen(esp32, onBack = nav::back)
            else com.bitlakelab.cavchat.ui.tools.ToolsScreen(support, onOpenConverter = {}, onOpenEsp32 = {}, onBack = nav::back)
        }
    }
}
