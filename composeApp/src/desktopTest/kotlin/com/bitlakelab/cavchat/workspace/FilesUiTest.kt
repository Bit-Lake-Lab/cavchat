package com.bitlakelab.cavchat.workspace

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.TestPlatform
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.workspace.ChatFiles
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.ui.chat.FilesPanelView
import com.bitlakelab.cavchat.ui.chat.MessageActions
import com.bitlakelab.cavchat.ui.chat.MessageList
import com.bitlakelab.cavchat.ui.chat.rememberFileActions
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The files of an answer as the user sees them: a card each, and the panel that shows them. */
@OptIn(ExperimentalTestApi::class)
class FilesUiTest {
    private val files = ChatFiles(ConversationStore(TestPlatform())).apply { show("llm_chat", "c1") }

    @AfterTest
    fun tearDown() { files.stopServer(); stopKoin() }

    @Test
    fun anAnswersFilesOpenInThePanel() = runComposeUiTest {
        startKoin { modules(module { single<PlatformActions> { object : PlatformActions { override fun openUrl(url: String) = true } } }) }
        val asked = mutableListOf<String>()
        val text = "Two files:\n\n```xlsx b.xlsx\n# Sheet: One\nItem,Cost\nRent,40\nFood,2\nTotal,=SUM(B2:B3)\n# Sheet: Two\nHello\n```\n\n```html index.html\n<p>hi</p>\n```\n\nAnd a table:\n\n| A | B |\n|---|---|\n| 1 | 2 |"
        val answer = ChatMessageRecord(role = MessageRole.Assistant, text = text, outputs = files.written("c1", text) { error(it) })
        setContent {
            MaterialTheme {
                val panel by files.panel.collectAsState()
                Column(Modifier.fillMaxSize()) {
                    MessageList(listOf(answer), busy = false, readMedia = { null }, modifier = Modifier.height(500.dp), actions = MessageActions(files = rememberFileActions(files)))
                    panel?.let { FilesPanelView(files, it.path, busy = false, onAsk = { t -> asked += t }) }
                }
            }
        }
        assertEquals(2, onAllNodesWithTag("file-card").fetchSemanticsNodes().size)
        // the source of a file is not in the answer: only its card
        assertEquals(0, onAllNodesWithText("SUM", substring = true).fetchSemanticsNodes().size)

        // the spreadsheet, with its total worked out, and its other sheet
        onNodeWithText("b.xlsx").performClick()
        onNodeWithText("42").assertExists()
        onNodeWithText("Two").performClick()
        onNodeWithText("Hello").assertExists()
        onNodeWithTag("file-code").performClick()
        onNodeWithText("Total,=SUM(B2:B3)").assertExists()

        // the page: no web view in a test, so it offers the browser; its error can be sent to the model
        runOnIdle { files.open("index.html") }
        onNodeWithTag("open-browser").assertExists()
        kotlinx.coroutines.runBlocking {
            val url = files.preview("index.html").substringBeforeLast('/') + "/__cavchat/report"
            java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI(url)).POST(java.net.http.HttpRequest.BodyPublishers.ofString("x is not defined")).build(),
                java.net.http.HttpResponse.BodyHandlers.discarding(),
            )
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-problems").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("ask-fix").performClick()
        assertEquals(listOf("index.html has this error: x is not defined. Fix it."), asked)

        // a table of the answer made a file
        onNodeWithTag("table-to-file").performClick()
        waitForIdle()
        assertEquals("table.xlsx", files.panel.value?.path)
        assertEquals("\"A\",\"B\"\n\"1\",\"2\"", files.source("table.xlsx"))

        onNodeWithTag("files-all").performClick()
        onNodeWithTag("files-zip").assertExists()
        onNodeWithTag("files-close").performClick()
        assertEquals(null, files.panel.value)
    }
}
