package com.bitlakelab.cavchat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.bitlakelab.cavchat.ui.common.Shortcuts
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.tasks.TaskId
import com.bitlakelab.cavchat.tasks.Tasks
import com.bitlakelab.cavchat.ui.chat.ChatScreen
import com.bitlakelab.cavchat.ui.agent.AgentScreen
import com.bitlakelab.cavchat.ui.promptlab.PromptLabScreen
import com.bitlakelab.cavchat.ui.common.EmptyState
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.home.ExploreScreen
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
import com.bitlakelab.cavchat.ui.models.ModelInfoScreen
import com.bitlakelab.cavchat.ui.models.ModelsScreen
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Where the app starts: a route other than Home when launched for one feature (benchmarks, deep links). */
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
        }
    }
}

@Composable
private fun Screen(route: Route, nav: Navigator) {
    when (route) {
        // the chat is the home screen, as in the big chat apps
        Route.Home -> ChatScreen(
            koinViewModel(key = "home-chat") { parametersOf(ChatFeatures.aiChat, null) }, nav::back,
            onOpenModels = { nav.go(Route.Models(TaskId.LLM_CHAT)) },
        )
        Route.Explore -> ExploreScreen(
            vm = koinViewModel(),
            onOpen = { nav.go(it) },
            onOpenSettings = { nav.go(Route.Settings) },
            onBack = nav::back,
        )
        Route.Settings -> SettingsScreen(vm = koinViewModel(), onBack = nav::back)
        is Route.Task -> TaskScreen(route, nav)
        is Route.Models -> ModelsScreen(
            vm = koinViewModel(key = "models-${route.taskId}") { parametersOf(route.taskId) },
            onBack = nav::back,
            onInfo = { nav.go(Route.ModelInfo(it)) },
            onTry = { task, model -> nav.go(Route.Task(task, model)) },
        )
        is Route.ModelInfo -> ModelInfoScreen(
            vm = koinViewModel(key = "info-${route.modelId}") { parametersOf(route.modelId) },
            onBack = nav::back,
            onTry = { task, model -> nav.go(Route.Task(task, model)) },
        )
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
        is Route.Benchmark -> com.bitlakelab.cavchat.ui.benchmark.BenchmarkScreen(
            koinViewModel(key = "benchmark-${route.modelId}") { parametersOf(route.modelId) },
            onBack = nav::back,
        )
    }
}

@Composable
private fun TaskScreen(route: Route.Task, nav: Navigator) {
    val openModels = { nav.go(Route.Models(route.taskId)) }
    val key = "${route.taskId}-${route.modelId}"
    when (route.taskId) {
        TaskId.LLM_CHAT -> ChatScreen(koinViewModel(key = key) { parametersOf(ChatFeatures.aiChat, route.modelId) }, nav::back, openModels)
        TaskId.LLM_MOBILE_ACTIONS -> ChatScreen(koinViewModel<com.bitlakelab.cavchat.ui.actions.MobileActionsViewModel>(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.LLM_TINY_GARDEN -> com.bitlakelab.cavchat.ui.garden.TinyGardenScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.LLM_AGENT_CHAT -> AgentScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.LLM_PROMPT_LAB -> PromptLabScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.LLM_ASK_IMAGE -> ChatScreen(koinViewModel(key = key) { parametersOf(ChatFeatures.askImage, route.modelId) }, nav::back, openModels)
        TaskId.SMART_ALBUM -> com.bitlakelab.cavchat.ui.embed.MediaSearchScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.VIDEO_MOMENT_FINDER -> com.bitlakelab.cavchat.ui.embed.VideoMomentsScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.BIOSAFETY_DOCS -> com.bitlakelab.cavchat.ui.embed.DocsRagScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.DECISION_LAB -> com.bitlakelab.cavchat.ui.embed.DecisionLabScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.MP_SCRAPBOOK -> com.bitlakelab.cavchat.ui.scrapbook.ScrapbookScreen(koinViewModel(key = key) { parametersOf(route.modelId) }, nav::back, openModels)
        TaskId.LLM_ASK_AUDIO -> ChatScreen(koinViewModel(key = key) { parametersOf(ChatFeatures.audioScribe, route.modelId) }, nav::back, openModels)
        TaskId.XR_LANGUAGE_TEACHER -> Placeholder(
            Tasks.byId(route.taskId)?.label ?: route.taskId, nav,
            "Gallery's XR Language Teacher runs on Android XR headsets, which this app does not target yet.",
        )
        else -> Placeholder(Tasks.byId(route.taskId)?.label ?: route.taskId, nav)
    }
}

@Composable
private fun Placeholder(title: String, nav: Navigator, why: String = "This feature is being built.") {
    Scaffold(topBar = { GalleryTopBar(title, onBack = nav::back) }) { p ->
        EmptyState(Icons.Outlined.Construction, title, why, Modifier.padding(p))
    }
}
