package com.bitlakelab.cavchat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.platform.desktopModule
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The conversation on the fake engine: download from the empty chat, Enter sends, the answer's
 * Markdown is drawn without its markers, regenerate and edit-and-resend replace the turn, and the
 * menu deletes the chat.
 */
@OptIn(ExperimentalTestApi::class)
class ConversationUiTest {
    @AfterTest
    fun tearDown() { stopKoin() }

    private fun SemanticsNodeInteractionsProvider.count(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun SemanticsNodeInteractionsProvider.hasText(text: String) =
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun sendRegenerateEditAndDelete() = runComposeUiTest {
        val dir = Files.createTempDirectory("cavchat-conversation").toString()
        System.setProperty("cavchat.dataDir", dir)
        // the tests' catalog, not the live one: its default chat model fits any machine
        val catalogFile = File(dir, "test-catalog.json").apply { writeText(PICKER_CATALOG) }
        File(dir, "settings.json").writeText("""{"catalogUrl":"${catalogFile.invariantSeparatorsPath}"}""")
        initKoin(desktopModule, LaunchOptions(), fakeEngine())
        val store = KoinPlatform.getKoin().get<ConversationStore>()
        val owner = object : ViewModelStoreOwner, LifecycleOwner {
            override val viewModelStore = ViewModelStore()
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) { App() }
        }
        // no model yet: the composer says so and the empty chat offers the download
        waitUntil(timeoutMillis = 15_000) { count("gate-download") > 0 }
        onNodeWithTag("chat-input").assertIsNotEnabled()
        onNodeWithTag("gate-download").performClick()
        waitForIdle()
        for (label in listOf("Accept and download", "Download anyway")) {
            if (hasText(label)) onNodeWithText(label).performClick()
        }
        waitUntil(timeoutMillis = 15_000) { count("empty-chat") > 0 }
        onNodeWithTag("model-in-use").assertExists()

        // Enter sends; the answer's Markdown shows without its asterisks
        onNodeWithTag("chat-input").performTextInput("First question")
        onNodeWithTag("chat-input").performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 15_000) { count("regenerate") > 0 }
        assertEquals(1, count("user-message"))
        assertEquals(true, hasText("This is the fake engine of the tests: no model ran."))
        assertEquals(false, hasText("**fake engine**"))

        // regenerate replaces the answer
        onNodeWithTag("regenerate").performClick()
        waitUntil(timeoutMillis = 15_000) { count("regenerate") > 0 && count("typing") == 0 }
        assertEquals(1, count("answer"))

        // edit the question (the action shows on hover) and send it again
        onNodeWithTag("user-message").performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("edit").fetchSemanticsNodes().any { n -> isEnabled().matches(n) } }
        onNodeWithTag("edit").performClick()
        onNodeWithTag("edit-input").performTextReplacement("Second question")
        onNodeWithTag("edit-send").performClick()
        waitUntil(timeoutMillis = 15_000) { hasText("You wrote: \"Second question\"") && count("regenerate") > 0 }
        assertEquals(1, count("user-message"))
        assertEquals(1, count("answer"))
        assertEquals(false, hasText("First question"))
        waitUntil(timeoutMillis = 5_000) { store.listAll().any { it.title == "Second question" } }

        // the menu deletes the chat
        onNodeWithTag("chat-menu").performClick()
        onNodeWithTag("chat-delete").performClick()
        onNodeWithTag("confirm-delete").performClick()
        waitUntil(timeoutMillis = 5_000) { count("empty-chat") > 0 }
        assertEquals(0, store.listAll().size)
    }
}
