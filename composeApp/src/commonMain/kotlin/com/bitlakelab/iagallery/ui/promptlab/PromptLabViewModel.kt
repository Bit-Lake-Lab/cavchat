package com.bitlakelab.iagallery.ui.promptlab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.Capability
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.feature.chat.ChatRequests
import com.bitlakelab.iagallery.feature.chat.MessageStats
import com.bitlakelab.iagallery.feature.chat.RunUpdate
import com.bitlakelab.iagallery.feature.chat.run
import com.bitlakelab.iagallery.feature.promptlab.PromptTemplate
import com.bitlakelab.iagallery.feature.promptlab.PromptTemplates
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.settings.ModelConfig
import com.bitlakelab.iagallery.settings.SettingsRepository
import com.bitlakelab.iagallery.tasks.TaskId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Prompt Lab: one prompt, one answer, no conversation. */
class PromptLabViewModel(
    initialModelId: String?,
    private val engines: EngineManager,
    private val manager: ModelManager,
    catalog: CatalogRepository,
    private val settings: SettingsRepository,
    platform: Platform,
    launch: LaunchRequests? = null,
) : ViewModel() {
    val host = ModelHost(listOf(TaskId.LLM_PROMPT_LAB), initialModelId, manager, catalog, settings, viewModelScope)

    data class State(
        val template: PromptTemplate = PromptTemplates.freeForm,
        /** The chosen option of each template, by template id. */
        val choices: Map<String, String> = emptyMap(),
        val input: String = "",
        val running: Boolean = false,
        /** The prompt the answer is for, as sent. */
        val sentPrompt: String? = null,
        val output: String = "",
        val reasoning: String? = null,
        val stats: MessageStats? = null,
        val error: String? = null,
        val finishReason: String? = null,
    ) {
        val choice: String? get() = template.option?.let { choices[template.id] ?: it.default }
        val prompt: String get() = template.prompt(input, choice)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val historyFile = Files.join(platform.dataDir, "prompt-lab", "history.json")
    private val _history = MutableStateFlow(loadHistory())
    /** Inputs run before, newest first. */
    val history: StateFlow<List<String>> = _history.asStateFlow()

    private var job: Job? = null

    init {
        launch?.takePrompt(TaskId.LLM_PROMPT_LAB)?.let { prompt ->
            setInput(prompt)
            viewModelScope.launch {
                launch.catalogReady.first { it }
                if (launch.autoDownload) {
                    val r = host.readiness.first { it !is ModelHost.Readiness.NoModel }
                    val e = host.selected.value
                    if (r is ModelHost.Readiness.NeedsDownload && e != null) {
                        if (manager.needsLicense(e) && launch.acceptLicense) manager.acceptLicense(e)
                        if (!manager.needsLicense(e)) host.prepare()
                    }
                }
                host.readiness.first { it is ModelHost.Readiness.Ready }
                run()
            }
        }
    }

    fun selectTemplate(t: PromptTemplate) = _state.update { it.copy(template = t) }
    fun choose(value: String) = _state.update { it.copy(choices = it.choices + (it.template.id to value)) }
    fun setInput(text: String) = _state.update { it.copy(input = text) }

    fun config(entry: CatalogEntry): ModelConfig = settings.modelConfig(entry)
    fun setConfig(entry: CatalogEntry, config: ModelConfig) {
        val old = settings.modelConfig(entry)
        settings.setModelConfig(entry.id, config)
        if (old.accelerator != config.accelerator) viewModelScope.launch { manager.unload(entry); host.prepare() }
    }

    fun run() {
        val entry = host.selected.value ?: return
        val s = _state.value
        if (s.running || s.input.isBlank()) return
        val prompt = s.prompt
        remember(s.input)
        _state.update { it.copy(running = true, sentPrompt = prompt, output = "", reasoning = null, stats = null, error = null, finishReason = null) }
        job = viewModelScope.launch {
            val config = settings.modelConfig(entry)
            val messages = buildList {
                if (config.systemPrompt.isNotBlank()) add(ChatMessage.system(config.systemPrompt))
                add(ChatMessage.user(prompt))
            }
            // single turn: no session, so nothing of an earlier run is reused
            val request = ChatRequests.request(messages, config, session = null, reasoning = config.thinking && entry.has(Capability.THINKING))
            try {
                engines.client.run(entry.model, request).collect { u ->
                    when (u) {
                        is RunUpdate.Text -> _state.update { it.copy(output = u.soFar) }
                        is RunUpdate.Done -> _state.update {
                            it.copy(
                                output = u.response.text.ifEmpty { it.output }, reasoning = u.response.reasoning,
                                stats = u.stats, finishReason = u.response.finishReason,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(finishReason = "cancelled") }
                throw e
            } catch (t: Throwable) {
                _state.update { it.copy(error = ModelManager.describe(t)) }
            } finally {
                _state.update { it.copy(running = false) }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    fun clearHistory() {
        _history.value = emptyList()
        Files.delete(historyFile)
    }

    private fun remember(input: String) {
        val list = (listOf(input.trim()) + _history.value.filter { it != input.trim() }).take(MAX_HISTORY)
        _history.value = list
        runCatching { Files.writeText(historyFile, Json.encodeToString(ListSerializer(String.serializer()), list)) }
    }

    private fun loadHistory(): List<String> = runCatching {
        Files.readText(historyFile)?.let { Json.decodeFromString(ListSerializer(String.serializer()), it) }
    }.getOrNull() ?: emptyList()

    companion object {
        const val MAX_HISTORY = 30
    }
}
