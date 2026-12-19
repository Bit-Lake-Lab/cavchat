package com.bitlakelab.cavchat.feature.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A chat screen with a conversation open: the history's rename, pin and delete go through it. */
interface LiveConversation {
    val conversationId: String
    fun rename(title: String)
    fun setPinned(pinned: Boolean)
    /** The open conversation was deleted: the screen starts a new one. */
    fun deleted()
}

/** What the history asks a chat screen to show next. */
sealed interface ChatRequest {
    /** [taskId]: the folder the conversation is kept in (the chat's, or a former tool's). */
    data class Open(val id: String, val taskId: String = com.bitlakelab.cavchat.tasks.TaskId.LLM_CHAT) : ChatRequest
    data object New : ChatRequest
}

/**
 * The link between the chat history (the sidebar) and the chat screens. A screen that shows a
 * conversation is the only one writing it, so the history's actions on an open conversation are
 * handed to that screen; the others go to the store.
 */
class ChatSessions(private val store: ConversationStore) {
    private val live = mutableListOf<LiveConversation>()
    private val _requests = MutableStateFlow<Map<String, ChatRequest>>(emptyMap())
    private val _current = MutableStateFlow<String?>(null)

    /** The conversation on screen, for the history to highlight. */
    val current: StateFlow<String?> = _current.asStateFlow()

    fun attach(c: LiveConversation) { if (live.none { it === c }) live.add(c) }
    fun detach(c: LiveConversation) { live.removeAll { it === c } }
    fun shown(id: String?) { _current.value = id }

    private fun liveFor(id: String) = live.lastOrNull { it.conversationId == id }

    fun rename(s: ConversationSummary, title: String) {
        if (title.isBlank()) return
        liveFor(s.id)?.rename(title.trim()) ?: store.rename(s.taskId, s.id, title)
    }

    fun setPinned(s: ConversationSummary, pinned: Boolean) {
        liveFor(s.id)?.setPinned(pinned) ?: store.setPinned(s.taskId, s.id, pinned)
    }

    fun delete(s: ConversationSummary) {
        store.delete(s.taskId, s.id)
        live.filter { it.conversationId == s.id }.forEach { it.deleted() }
    }

    /** Asks the chat screen of [taskId] to open a conversation or start a new one (now, or when it opens). */
    fun request(taskId: String, r: ChatRequest) = _requests.update { it + (taskId to r) }

    /** The request waiting for [taskId], taken once. */
    fun take(taskId: String): ChatRequest? {
        var taken: ChatRequest? = null
        _requests.update { m -> taken = m[taskId]; m - taskId }
        return taken
    }

    val requests: StateFlow<Map<String, ChatRequest>> = _requests.asStateFlow()
}
