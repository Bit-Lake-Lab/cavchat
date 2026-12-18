package com.bitlakelab.cavchat.ui.garden

import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.RuntimeSupport
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.garden.GardenTools
import com.bitlakelab.cavchat.feature.garden.TinyGarden
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.ui.chat.ChatViewModel

/** Tiny Garden: one command at a time, its function calls played on the garden. */
class TinyGardenViewModel(
    initialModelId: String?,
    engines: EngineManager,
    manager: ModelManager,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    store: ConversationStore,
    launch: LaunchRequests?,
    support: RuntimeSupport,
    val garden: TinyGarden = TinyGarden(),
) : ChatViewModel(ChatFeatures.tinyGarden, initialModelId, engines, manager, catalog, settings, store, launch, support) {

    private val tools = GardenTools(garden)

    override suspend fun respond(entry: CatalogEntry) {
        val answer = stream(entry, tools = tools.specs, extraSystem = tools.systemPrompt(), lastTurnOnly = true) ?: return
        if (answer.toolCalls.isEmpty()) {
            if (answer.text.isBlank()) add(ChatMessageRecord(role = MessageRole.Info, text = "The model did not call a garden function."))
            return
        }
        for (call in answer.toolCalls) {
            val r = tools.call(call.name, call.argumentsJson)
            add(ChatMessageRecord(role = MessageRole.Tool, text = r.text, toolCallId = call.id, toolName = call.name, card = r.card))
        }
    }

    override fun newChat() {
        super.newChat()
        garden.reset()
    }
}
