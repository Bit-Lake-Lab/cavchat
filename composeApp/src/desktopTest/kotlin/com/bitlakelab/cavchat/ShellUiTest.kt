package com.bitlakelab.cavchat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasContentDescriptionExactly
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.Conversation
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.chat.nowMs
import com.bitlakelab.cavchat.platform.desktopModule
import com.bitlakelab.cavchat.settings.EngineMode
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatform
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app's frame on a wide window: the sidebar's history, its actions, its search and the account. */
@OptIn(ExperimentalTestApi::class)
class ShellUiTest {
    @AfterTest
    fun tearDown() { stopKoin() }

    @Test
    fun sidebarListsOpensRenamesAndSearchesChats() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-shell").toString()
        System.setProperty("cavchat.dataDir", dir)
        java.io.File(dir, "settings.json").writeText("""{"engineMode":"Demo"}""")
        initKoin(desktopModule, LaunchOptions(engine = EngineMode.Demo))
        val store = KoinPlatform.getKoin().get<ConversationStore>()
        fun chat(title: String, daysAgo: Int, task: String = "llm_chat") = Conversation(
            taskId = task, title = title, updatedAt = nowMs() - daysAgo * 86_400_000L,
            messages = listOf(ChatMessageRecord(role = MessageRole.User, text = "$title question"), ChatMessageRecord(role = MessageRole.Assistant, text = "An answer about $title")),
        ).also(store::save)
        val rainbows = chat("Rainbows", 0)
        chat("Weekend trip", 3)
        chat("Old haiku", 45)
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Rainbows").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Today").assertExists()
        onNodeWithText("Previous 7 days").assertExists()
        onNodeWithTag("chat-${rainbows.id}").performClick()
        waitUntil(timeoutMillis = 5_000) { store.sessions.current.value == rainbows.id }

        // rename from the chat's menu
        onNodeWithTag("chat-${rainbows.id}").onChildren().filter(hasContentDescriptionExactly("Chat options")).onFirst().performClick()
        onNodeWithText("Rename").performClick()
        onNodeWithTag("rename-field").performTextReplacement("Light and water")
        onAllNodes(hasText("Rename")).onLast().performClick()
        waitUntil(timeoutMillis = 5_000) { store.listAll().any { it.title == "Light and water" } }

        // search by the text of the answers
        onNodeWithTag("chat-search").performTextInput("weekend")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Light and water").fetchSemanticsNodes().isEmpty() }
        onNodeWithText("Weekend trip").assertExists()
        onNodeWithContentDescription("Clear the search").performClick()

        // no tools in the sidebar: the chats, CavCode and a new chat
        assertTrue(onAllNodesWithText("All tools").fetchSemanticsNodes().isEmpty())
        onNodeWithTag("nav-cavcode").assertExists()
        // the account at the foot: signed out, "Sign in"
        onNodeWithTag("account-row").assertExists()
        onNodeWithText("Sign in").assertExists()
        assertTrue(onAllNodesWithText("Settings").fetchSemanticsNodes().isEmpty()) // Settings lives in the account menu
        onNodeWithTag("new-chat").performClick()
        waitForIdle()
        assertEquals(3, store.listAll().size)
        assertTrue(store.listAll().none { it.title == "Rainbows" })
    }
}
