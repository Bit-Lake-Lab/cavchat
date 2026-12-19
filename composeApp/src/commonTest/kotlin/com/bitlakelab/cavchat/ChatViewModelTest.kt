package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavchat.ui.chat.PendingAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun kotlinx.coroutines.test.TestScope.readyChat(modelId: String = "chat"): Pair<TestApp, ChatViewModel> {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val app = TestApp(backgroundScope).start()
        app.models.acceptLicense(app.catalog.entry(modelId)!!)
        app.models.download(app.catalog.entry(modelId)!!)
        val vm = ChatViewModel(ChatFeatures.aiChat, modelId, app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform))
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }
        return app to vm
    }

    @Test
    fun sendStreamsAnAnswerWithStatsAndKeepsTheConversation() = runTest {
        val (app, vm) = readyChat()
        vm.send("Hello model")
        vm.busy.first { !it }
        val msgs = vm.conversation.value.messages
        assertEquals(listOf(MessageRole.User, MessageRole.Assistant), msgs.map { it.role })
        val answer = msgs.last()
        assertTrue(answer.text.contains("Hello model"))
        val stats = assertNotNull(answer.stats)
        assertTrue(stats.completionTokens > 0)
        assertEquals("stop", answer.finishReason)
        assertEquals("Hello model", vm.conversation.value.title)

        // multi-turn: the second request carries the whole conversation
        vm.send("And again")
        vm.busy.first { !it }
        assertEquals(4, vm.conversation.value.messages.size)

        // kept on disk, listed in the history, reopened
        val id = vm.conversation.value.id
        assertEquals(listOf(id), vm.history.value.map { it.id })
        vm.newChat()
        assertTrue(vm.conversation.value.messages.isEmpty())
        vm.open(id)
        assertEquals(4, vm.conversation.value.messages.size)
        vm.delete(id)
        assertTrue(vm.history.value.isEmpty())
        assertTrue(ConversationStore(app.platform).list("llm_chat").isEmpty())
    }

    @Test
    fun stopCancelsTheAnswer() = runTest {
        val (_, vm) = readyChat()
        vm.send("a long question")
        vm.busy.first { it }
        vm.stop()
        vm.busy.first { !it }
        assertEquals("cancelled", vm.conversation.value.messages.last().finishReason)
    }

    @Test
    fun imagesAreStoredAndSent() = runTest {
        val (_, vm) = readyChat("vision")
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        vm.send("What is this?", listOf(PendingAttachment(PendingAttachment.Kind.Image, "x.jpg", "image/jpeg", jpeg)))
        vm.busy.first { !it }
        val user = vm.conversation.value.messages.first()
        assertEquals(1, user.images.size)
        assertTrue(vm.readMedia(user.images.single())!!.contentEquals(jpeg))
        assertTrue(vm.conversation.value.messages.last().text.contains("1 image"))
    }

    @Test
    fun videosGoAsStillsAndSoundAndTextFilesAsText() = runTest {
        val (_, vm) = readyChat("vision")
        val still = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9)
        val wav = com.bitlakelab.cavchat.media.Wav.encodePcm16(ShortArray(1600), 16000)
        val video = PendingAttachment(
            PendingAttachment.Kind.Video, "clip.mp4", "image/jpeg", still, frames = listOf(still, still, still), audio = wav, durationMs = 3_000,
        )
        val file = PendingAttachment(PendingAttachment.Kind.Text, "notes.md", "text/plain", "# Plan\nShip it".encodeToByteArray())
        vm.send("Sum it up", listOf(video, file))
        vm.busy.first { !it }
        val user = vm.conversation.value.messages.first()
        val v = user.videos.single()
        assertEquals(3, v.frames.size)
        assertNotNull(v.audio)
        assertEquals("notes.md", user.files.single().name)
        assertEquals("# Plan\nShip it", vm.readMedia(user.files.single().path)!!.decodeToString())
        // the fake engine counts what it was given: three stills and one clip
        val answer = vm.conversation.value.messages.last().text
        assertTrue(answer.contains("3 image"), answer)
        assertTrue(answer.contains("1 audio"), answer)
        assertTrue(answer.contains("notes.md"), answer)
    }

    @Test
    fun configChangesAreKeptPerModel() = runTest {
        val (app, vm) = readyChat()
        val e = app.catalog.entry("chat")!!
        vm.setConfig(e, vm.config(e).copy(temperature = 0.2f, maxTokens = 2))
        assertEquals(0.2f, app.settings.modelConfig(e).temperature)
        vm.send("count to ten please")
        vm.busy.first { !it }
        assertEquals("length", vm.conversation.value.messages.last().finishReason)
        assertEquals(2, vm.conversation.value.messages.last().stats!!.completionTokens)
    }
}
