package com.bitlakelab.iagallery.ui.actions

import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.engine.RuntimeSupport
import com.bitlakelab.iagallery.feature.actions.MobileActions
import com.bitlakelab.iagallery.feature.chat.ChatFeatures
import com.bitlakelab.iagallery.feature.chat.ChatMessageRecord
import com.bitlakelab.iagallery.feature.chat.ConversationStore
import com.bitlakelab.iagallery.feature.chat.MessageRole
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.settings.SettingsRepository
import com.bitlakelab.iagallery.ui.chat.ChatViewModel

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
