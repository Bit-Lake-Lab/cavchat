package com.bitlakelab.cavchat.ui.actions

import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.RuntimeSupport
import com.bitlakelab.cavchat.feature.actions.MobileActions
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.ui.chat.ChatViewModel

/**
 * Mobile Actions: each command goes alone to the model with the action tools; the calls it makes
 * are done by the platform and shown as cards. No second turn: FunctionGemma answers with calls only.
 */
class MobileActionsViewModel(
    initialModelId: String?,
    engines: EngineManager,
    manager: ModelManager,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    store: ConversationStore,
    launch: LaunchRequests?,
    support: RuntimeSupport,
    private val actions: MobileActions,
) : ChatViewModel(ChatFeatures.mobileActions, initialModelId, engines, manager, catalog, settings, store, launch, support) {

    override suspend fun respond(entry: CatalogEntry) {
        val answer = stream(entry, tools = actions.specs, extraSystem = actions.systemPrompt(), lastTurnOnly = true) ?: return
        if (answer.toolCalls.isEmpty()) {
            if (answer.text.isBlank()) add(ChatMessageRecord(role = MessageRole.Info, text = "The model did not call a function."))
            return
        }
        for (call in answer.toolCalls) {
            val r = actions.call(call.name, call.argumentsJson)
            add(ChatMessageRecord(role = MessageRole.Tool, text = r.text, toolCallId = call.id, toolName = call.name, card = r.card))
        }
    }
}
