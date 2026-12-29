package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.FileOutput
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.workspace.ChatFiles
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.cavs.mesh.ToolCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The chat with a model that makes files: told how, its files saved with the answer, tools to change them. */
@OptIn(ExperimentalCoroutinesApi::class)
class FilesChatTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private class Answer(val text: String, val calls: List<ToolCall> = emptyList(), val hold: CompletableDeferred<Unit>? = null)

    /** Answers with what the test wrote, in order. */
    private class Scripted(private val inner: FakeMeshClient, val answers: ArrayDeque<Answer>) : MeshClient by inner {
        val requests = mutableListOf<ChatRequest>()
        override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> = flow {
            requests += request
            val a = answers.removeFirst()
            var done: ChatResponse? = null
            inner.chatStream(model, request).collect { if (it is ChatEvent.Done) done = it.response }
            a.text.chunked(20).forEach { emit(ChatEvent.Delta(it)) }
            a.hold?.await()
            emit(ChatEvent.Done(done!!.copy(text = a.text, toolCalls = a.calls, finishReason = if (a.calls.isEmpty()) "stop" else "tool_calls")))
        }
    }

    private class Chat(val vm: ChatViewModel, val files: ChatFiles, val store: ConversationStore, val app: TestApp, val runtime: () -> Scripted)

    private suspend fun TestScope.chat(modelId: String, vararg answers: Answer): Chat {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var rt: Scripted? = null
        val app = TestApp(backgroundScope, runtime = { _ -> Scripted(FakeMeshClient(null, tokenDelayMs = 0, stepDelayMs = 0), ArrayDeque(answers.toList())).also { rt = it } }).start()
        val e = app.catalog.entry(modelId)!!
        app.models.acceptLicense(e)
        app.models.download(e)
        val store = ConversationStore(app.platform)
        val files = ChatFiles(store)
        val vm = ChatViewModel(ChatFeatures.aiChat, modelId, app.engines, app.models, app.catalog, app.settings, store, files = files)
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }
        return Chat(vm, files, store, app, { rt!! })
    }

    private suspend fun Chat.say(t: String) { vm.send(t); vm.busy.first { !it } }
    private fun ChatRequest.system() = messages.firstOrNull { it.role == Role.System }?.parts?.filterIsInstance<Part.Text>()?.joinToString { it.text }.orEmpty()

    private val page = "Here:\n\n```html index.html\n<h1>One</h1>\n```\n\nA page."

    @Test
    fun aPageOpensByItselfHoweverFastItComes() = runTest {
        val page = "<!DOCTYPE html>\n<html><body><h1>Clicks</h1></body></html>"
        val hold = CompletableDeferred<Unit>()
        val c = chat(
            "chat",
            Answer("```html index.html\n$page\n```"),
            Answer("```html\n$page\n```"),
            Answer("```html index.html\n$page\n```", hold = hold),
        )
        c.files.beside = true
        // nothing draws here: what opens it is the answer
        c.say("Make a web page that counts clicks")
        assertEquals("index.html", c.files.panel.value?.path)
        // the file's name is only known at the end
        c.files.close()
        c.say("Make a web page that counts clicks")
        assertTrue(c.files.panel.value?.path?.endsWith(".html") == true, "${c.files.panel.value}")
        // closed while it is written, it stays closed
        c.files.close()
        c.vm.send("Make a web page that counts clicks")
        c.files.panel.first { it != null }
        c.files.close()
        hold.complete(Unit)
        c.vm.busy.first { !it }
        assertNull(c.files.panel.value)
    }

    @Test
    fun aModelWithoutToolsMakesAFileWhenAsked() = runTest {
        val c = chat("chat", Answer("Hello."), Answer(page), Answer(page.replace("One", "Two")))
        c.say("Say hello")
        assertFalse("create files" in c.runtime().requests[0].system(), "a plain message costs nothing more")
        c.say("Make a web page with a title")
        assertTrue("create files" in c.runtime().requests[1].system())
        assertTrue(c.runtime().requests[1].tools.isEmpty())
        assertTrue(c.runtime().requests[1].maxTokens!! > c.runtime().requests[0].maxTokens!!)
        val m = c.vm.conversation.value.messages.last()
        assertEquals(listOf(FileOutput("index.html", 1)), m.outputs)
        assertEquals("<h1>One</h1>", c.files.source("index.html"))
        assertTrue(c.files.drafts.value.isEmpty())
        // the next change is a new version, in the same chat
        c.say("change the title")
        assertEquals(2, c.files.files.value.single().version)
        // saved with the conversation, and gone with it
        val saved = c.store.load("llm_chat", c.vm.conversation.value.id)!!
        assertEquals(listOf(FileOutput("index.html", 2)), saved.messages.last().outputs)
        val path = c.files.location("index.html")!!
        assertTrue(Files.exists(path))
        c.vm.deleteCurrent()
        assertFalse(Files.exists(path))
        assertTrue(c.files.files.value.isEmpty())
    }

    @Test
    fun aModelWithToolsReadsAndEditsOnceThereAreFiles() = runTest {
        val c = chat(
            "vision", Answer(page),
            Answer("", listOf(ToolCall("1", "edit_file", """{"path":"index.html","old_text":"One","new_text":"Two"}"""))),
            Answer("Changed."),
        )
        c.say("A web page")
        assertTrue(c.runtime().requests[0].tools.isEmpty(), "nothing to read or change yet")
        c.say("Title: Two")
        assertEquals(listOf("list_files", "read_file", "edit_file"), c.runtime().requests[1].tools.map { it.name })
        assertTrue("\"enum\":[\"index.html\"]" in c.runtime().requests[1].tools[2].parametersJson, "only the files there are")
        assertTrue(c.runtime().requests[1].tools.all { it.strict })
        assertEquals("<h1>Two</h1>", c.files.source("index.html"))
        val tool = c.vm.conversation.value.messages.single { it.role == MessageRole.Tool }
        assertEquals(listOf(FileOutput("index.html", 2)), tool.outputs)
        assertEquals("Edited index.html", tool.card?.title)
        assertEquals("Changed.", c.vm.conversation.value.messages.last().text)
    }

    @Test
    fun aFileShowsWhileItIsWrittenAndACutOneIsNotSaved() = runTest {
        val hold = CompletableDeferred<Unit>()
        val c = chat("vision", Answer("```html index.html\n<h1>One</h1>\n<p>and mo", hold = hold))
        c.vm.send("A web page")
        // the text comes a few times a second: what has come of the page is there
        assertEquals("index.html" to false, c.files.drafts.value.single().let { it.name to it.closed })
        c.vm.stop()
        c.vm.busy.first { !it }
        assertTrue(c.files.drafts.value.isEmpty() && c.files.files.value.isEmpty())
        assertTrue(c.vm.conversation.value.messages.last().outputs.isEmpty())
    }

    @Test
    fun withFilesOffTheModelIsNotToldAndNothingIsSaved() = runTest {
        val c = chat("vision", Answer(page))
        c.app.settings.update { it.copy(createFiles = false) }
        c.say("Make a web page")
        assertEquals("", c.runtime().requests.single().system())
        assertTrue(c.files.files.value.isEmpty())
    }

    @Test
    fun aLimitTheUserSetStays() = runTest {
        val c = chat("vision", Answer(page))
        val e = c.vm.host.selected.value!!
        c.vm.setConfig(e, c.vm.config(e).copy(maxTokens = 500))
        c.say("Make a web page")
        assertEquals(500, c.runtime().requests.single().maxTokens)
    }

    @Test
    fun toolsRefuseWhatIsNotAFileOfTheChat() = runTest {
        val c = chat("vision", Answer(page))
        c.say("A web page")
        val id = c.vm.conversation.value.id
        assertTrue("error" in c.files.tool(id, "read_file", """{"path":"../../settings.json"}""")!!.text)
        assertTrue("error" in c.files.tool(id, "edit_file", "nonsense")!!.text)
        assertTrue("index.html" in c.files.tool(id, "list_files", "")!!.text)
        assertNull(c.files.tool(id, "load_skill", "{}"))
        assertEquals("b.csv", c.files.tool(id, "write_file", """{"filename":"b.csv","content":"a,1"}""")!!.output?.path)
    }
}
