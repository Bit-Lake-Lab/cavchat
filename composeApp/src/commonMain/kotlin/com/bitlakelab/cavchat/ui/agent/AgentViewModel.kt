package com.bitlakelab.cavchat.ui.agent

import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.RuntimeSupport
import com.bitlakelab.cavchat.feature.agent.AgentToolbox
import com.bitlakelab.cavchat.feature.agent.Skill
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Agent Skills: the chat with Gallery's tool loop (load_skill, run_js, run_intent). */
class AgentViewModel(
    initialModelId: String?,
    engines: EngineManager,
    manager: ModelManager,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    store: ConversationStore,
    launch: LaunchRequests?,
    support: RuntimeSupport,
    val skills: SkillRepository,
    private val toolbox: AgentToolbox,
) : ChatViewModel(ChatFeatures.agentSkills, initialModelId, engines, manager, catalog, settings, store, launch, support) {

    private val _adding = MutableStateFlow<String?>(null)
    /** The state of adding a skill from a URL: null, "…" while fetching, or the error. */
    val adding: StateFlow<String?> = _adding.asStateFlow()

    init {
        viewModelScope.launch { runCatching { skills.load() } }
    }

    override suspend fun respond(entry: CatalogEntry) {
        skills.load()
        repeat(MAX_STEPS) {
            val answer = stream(entry, tools = toolbox.specs, extraSystem = toolbox.systemPrompt()) ?: return
            if (answer.toolCalls.isEmpty()) return
            for (call in answer.toolCalls) {
                val r = toolbox.call(call.name, call.argumentsJson)
                add(
                    ChatMessageRecord(
                        role = MessageRole.Tool, text = r.text, toolCallId = call.id, toolName = call.name, card = r.card,
                    ),
                )
            }
        }
        add(ChatMessageRecord(role = MessageRole.Info, text = "Stopped after $MAX_STEPS tool steps."))
    }

    fun setEnabled(skill: Skill, on: Boolean) = skills.setEnabled(skill.name, on)

    fun remove(skill: Skill) = skills.remove(skill.name)

    fun addFromUrl(url: String, onDone: () -> Unit) {
        _adding.value = "…"
        viewModelScope.launch {
            skills.addFromUrl(url).fold(
                onSuccess = { _adding.value = null; onDone() },
                onFailure = { _adding.value = it.message ?: "could not add the skill" },
            )
        }
    }

    companion object {
        const val MAX_STEPS = 6
    }
}
