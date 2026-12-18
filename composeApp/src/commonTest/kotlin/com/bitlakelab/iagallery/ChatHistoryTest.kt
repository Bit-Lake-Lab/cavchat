package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.feature.chat.ChatFeatures
import com.bitlakelab.iagallery.feature.chat.ChatMessageRecord
import com.bitlakelab.iagallery.feature.chat.ChatRequest
import com.bitlakelab.iagallery.feature.chat.Conversation
import com.bitlakelab.iagallery.feature.chat.ConversationStore
import com.bitlakelab.iagallery.feature.chat.ConversationSummary
import com.bitlakelab.iagallery.feature.chat.HistoryGroups
import com.bitlakelab.iagallery.feature.chat.MessageRole
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.ui.chat.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChatHistoryTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val utc = TimeZone.UTC
    private fun at(y: Int, mo: Int, d: Int, h: Int = 12) = LocalDateTime(y, mo, d, h, 0).toInstant(utc).toEpochMilliseconds()
    private fun chat(id: String, updated: Long, pinned: Boolean = false, title: String = id, text: String = "") =
        ConversationSummary(id, "llm_chat", title, updated, 2, pinned = pinned, searchText = (title + "\n" + text).lowercase())

    @Test
    fun groupsByDayWeekMonthWithPinnedFirst() {
        val now = at(2026, 12, 18, 9)
        val items = listOf(
            chat("today", at(2026, 12, 18, 1)),
            chat("yesterday-late", at(2026, 12, 17, 23)),
            chat("week", at(2026, 12, 12)),
            chat("week-edge", at(2026, 12, 11)),
            chat("month", at(2026, 11, 25)),
            chat("november", at(2026, 11, 2)),
            chat("old", at(2025, 3, 4)),
            chat("pinned-old", at(2025, 1, 1), pinned = true),
        )
        val groups = HistoryGroups.group(items.shuffled(), now, utc)
        assertEquals(
            listOf("Pinned", "Today", "Yesterday", "Previous 7 days", "Previous 30 days", "November 2026", "March 2025"),
            groups.map { it.label },
        )
        assertEquals(listOf("pinned-old"), groups[0].items.map { it.id })
        assertEquals(listOf("week", "week-edge"), groups[3].items.map { it.id })
        assertEquals(listOf("month"), groups[4].items.map { it.id })
        // midnight in the user's zone decides "today"
        val tokyo = TimeZone.of("Asia/Tokyo")
        assertEquals("Today", HistoryGroups.group(listOf(chat("x", at(2026, 12, 17, 23))), now, tokyo).single().label)
    }

    @Test
    fun searchMatchesTitleAndTextWithEveryWord() {
        val items = listOf(
            chat("a", 3, title = "Rainbows", text = "Light bends in water drops"),
            chat("b", 2, title = "Trip ideas", text = "A weekend in the mountains"),
            chat("c", 1, title = "Haiku", text = "The sea at night"),
        )
        assertEquals(listOf("a"), HistoryGroups.search(items, "rainbow").map { it.id })
        assertEquals(listOf("b"), HistoryGroups.search(items, "WEEKEND mountains").map { it.id })
        assertEquals(emptyList(), HistoryGroups.search(items, "weekend sea").map { it.id })
        assertEquals(3, HistoryGroups.search(items, "  ").size)
    }

    @Test
    fun storeListsEveryTaskRenamesPinsAndDeletesAttachments() {
        val store = ConversationStore(TestPlatform())
        val user = ChatMessageRecord(role = MessageRole.User, text = "What is in this photo?")
        val a = Conversation(taskId = "llm_chat", title = "First", messages = listOf(user), updatedAt = 10)
        val b = Conversation(taskId = "llm_ask_image", title = "Photo", messages = listOf(user), updatedAt = 20)
        val empty = Conversation(taskId = "llm_chat", title = "Nothing said")
        val before = store.changes.value
        store.save(a); store.save(b); store.save(empty)
        assertTrue(store.changes.value > before)
        assertEquals(listOf(b.id, a.id), store.listAll().map { it.id })

        store.rename("llm_chat", a.id, "  Renamed  ")
        store.rename("llm_chat", a.id, " ")
        store.setPinned("llm_chat", a.id, true)
        val s = store.listAll().first { it.id == a.id }
        assertEquals("Renamed", s.title)
        assertTrue(s.pinned)
        assertTrue("what is in this photo" in s.searchText)

        val media = store.saveAttachment("llm_ask_image", b.id, "x.jpg", byteArrayOf(1, 2, 3))
        assertTrue(Files.exists(media))
        store.delete("llm_ask_image", b.id)
        assertFalse(Files.exists(media))
        assertEquals(listOf(a.id), store.listAll().map { it.id })
    }

    private suspend fun kotlinx.coroutines.test.TestScope.readyChat(store: (TestApp) -> ConversationStore): Triple<TestApp, ConversationStore, ChatViewModel> {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val app = TestApp(backgroundScope).start()
        val e = app.catalog.entry("chat")!!
        app.models.acceptLicense(e)
        app.models.download(e)
        val st = store(app)
        val vm = ChatViewModel(ChatFeatures.aiChat, "chat", app.engines, app.models, app.catalog, app.settings, st)
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }
        return Triple(app, st, vm)
    }

    @Test
    fun historyActionsReachTheOpenConversation() = runTest {
        val (_, store, vm) = readyChat { ConversationStore(it.platform) }
        vm.send("Tell me about rainbows")
        vm.busy.first { !it }
        val summary = store.listAll().single()

        // rename and pin through the history: the screen holding it writes them
        store.sessions.rename(summary, "Rainbows")
        store.sessions.setPinned(summary, true)
        assertEquals("Rainbows", vm.conversation.value.title)
        vm.send("And double rainbows?")
        vm.busy.first { !it }
        val again = store.listAll().single()
        assertEquals("Rainbows", again.title)
        assertTrue(again.pinned)

        // a new chat, then the history opens the old one again
        store.sessions.request(ChatFeatures.aiChat.taskId, ChatRequest.New)
        assertTrue(vm.conversation.value.messages.isEmpty())
        store.sessions.request(ChatFeatures.aiChat.taskId, ChatRequest.Open(summary.id))
        assertEquals(summary.id, vm.conversation.value.id)
        assertNull(store.sessions.take(ChatFeatures.aiChat.taskId))

        // deleted from the history while open: the screen starts over and does not write it back
        store.sessions.delete(again)
        assertTrue(vm.conversation.value.messages.isEmpty())
        vm.send("A fresh question")
        vm.busy.first { !it }
        assertEquals(listOf("A fresh question"), store.listAll().map { it.title })
    }

    @Test
    fun aStoppedAnswerDoesNotLeakIntoTheNextChat() = runTest {
        val (_, store, vm) = readyChat { ConversationStore(it.platform) }
        vm.send("a long question")
        vm.busy.first { it }
        vm.newChat()
        vm.busy.first { !it }
        assertTrue(vm.conversation.value.messages.isEmpty())
        assertEquals(1, store.listAll().size)
    }
}
