package com.bitlakelab.cavchat.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.catalog.Capability
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.RuntimeSupport
import com.bitlakelab.cavchat.feature.chat.ChatFeature
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.ChatRequest
import com.bitlakelab.cavchat.feature.chat.ChatRequests
import com.bitlakelab.cavchat.feature.chat.LiveConversation
import com.bitlakelab.cavchat.feature.chat.Conversation
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.ConversationSummary
import com.bitlakelab.cavchat.feature.chat.FileRecord
import com.bitlakelab.cavchat.feature.chat.VideoRecord
import com.bitlakelab.cavchat.feature.agent.AgentToolbox
import com.bitlakelab.cavchat.feature.agent.Skill
import com.bitlakelab.cavchat.feature.agent.SkillPrompts
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.feature.agent.ToolResult
import com.bitlakelab.cavchat.feature.chat.ToolCard
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.chat.RunUpdate
import com.bitlakelab.cavchat.feature.chat.doneWith
import com.bitlakelab.cavchat.feature.chat.newId
import com.bitlakelab.cavchat.feature.chat.nowMs
import com.bitlakelab.cavchat.feature.chat.run
import com.bitlakelab.cavchat.feature.chat.titleFrom
import com.bitlakelab.cavchat.feature.workspace.ChatFiles
import com.bitlakelab.cavchat.feature.workspace.FileBlocks
import com.bitlakelab.cavchat.feature.workspace.WorkspacePrompts
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.settings.Accelerator
import com.bitlakelab.cavchat.settings.ModelConfig
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** An attachment waiting in the composer. */
/**
 * Something attached to the message being written. [bytes]: the image, the WAV, the text (UTF-8),
 * or a video's first still; a video also carries its [frames] and its sound ([audio], WAV).
 */
class PendingAttachment(
    val kind: Kind,
    val name: String,
    val mime: String,
    val bytes: ByteArray,
    val frames: List<ByteArray> = emptyList(),
    val audio: ByteArray? = null,
    val durationMs: Long = 0,
    /** What is missing from it, shown with it ("This video has no sound."). */
    val note: String? = null,
) {
    enum class Kind { Image, Audio, Video, Text }
}

/**
 * A multi-turn chat with one model: streaming, stop, conversations kept on disk, per-model
 * settings. What a message can carry (images, audio) follows the model.
 */
open class ChatViewModel(
    val feature: ChatFeature,
    initialModelId: String?,
    protected val engines: EngineManager,
    protected val manager: ModelManager,
    protected val catalog: CatalogRepository,
    protected val settings: SettingsRepository,
    protected val store: ConversationStore,
    launch: LaunchRequests? = null,
    val support: RuntimeSupport = RuntimeSupport(),
    /** The skills: models that call tools use the enabled ones; any model takes one picked with /. */
    val skills: SkillRepository? = null,
    private val toolbox: AgentToolbox? = null,
    /** The files the models make in this chat; null: they make none. */
    val files: ChatFiles? = null,
) : ViewModel(), LiveConversation {
    /** A model the launch named, else the default model, else the one picked last. */
    val host = ModelHost(
        listOf(feature.modelTask),
        initialModelId ?: settings.settings.value.let { s -> s.defaultModel.ifBlank { s.lastModel }.ifBlank { null } },
        manager, catalog, settings, viewModelScope,
    )

    /** The user picked [id] in the model picker: this chat uses it, and the next chats start with it. */
    fun pickModel(id: String) {
        host.select(id)
        settings.update { it.copy(lastModel = id) }
    }

    private val _conversation = MutableStateFlow(Conversation(taskId = feature.taskId))
    val conversation: StateFlow<Conversation> = _conversation.asStateFlow()

    /** Models whose GPU failed in this run, now on the CPU, with why. */
    val gpuFailed: StateFlow<Map<String, String>> = manager.gpuFailed

    /** Whether the app chooses where the model runs: it offers the CPU only then. */
    val picksDevice: Boolean get() = manager.picksDevice

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _history = MutableStateFlow<List<ConversationSummary>>(emptyList())
    val history: StateFlow<List<ConversationSummary>> = _history.asStateFlow()

    private var job: Job? = null

    private val _skill = MutableStateFlow<Skill?>(null)
    /** The skill picked for the next message (with / or the skills button); cleared once sent. */
    val pickedSkill: StateFlow<Skill?> = _skill.asStateFlow()

    fun pickSkill(skill: Skill?) { _skill.value = skill }

    /** Whether [skill] can be used with [entry]: a skill with scripts or device actions needs tools, and its scripts must run here. */
    fun canUse(skill: Skill, entry: CatalogEntry): Boolean =
        (!skill.needsTools || entry.has(com.bitlakelab.cavchat.catalog.Capability.TOOLS)) && toolbox?.runsHere(skill) != false

    override val conversationId: String get() = _conversation.value.id

    init {
        skills?.let { r -> viewModelScope.launch { runCatching { r.load() } } }
        refreshHistory()
        store.sessions.attach(this)
        files?.let { f -> viewModelScope.launch { conversation.collect { f.show(it.taskId, it.id) } } }
        // the chat history asks this screen to open a conversation or start a new one
        viewModelScope.launch {
            store.sessions.requests.collect { pending ->
                if (feature.taskId in pending) {
                    when (val r = store.sessions.take(feature.taskId)) {
                        is ChatRequest.Open -> if (r.id != _conversation.value.id) open(r.id, r.taskId)
                        ChatRequest.New -> if (_conversation.value.messages.isNotEmpty()) newChat()
                        null -> Unit
                    }
                }
            }
        }
        launch?.takePrompt()?.let { prompt ->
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
                if (launch.autoUpdate) host.selected.value?.let { e ->
                    // the runtime says whether the catalog moved on once it has read it
                    if (kotlinx.coroutines.withTimeoutOrNull(LAUNCH_UPDATE_WAIT_MS) { manager.updates.first { e.id in it } } != null) {
                        manager.update(e)
                        manager.updates.first { e.id !in it }
                    }
                }
                host.readiness.first { it is ModelHost.Readiness.Ready }
                send(prompt, launch.attachments())
            }
        }
    }

    fun config(entry: CatalogEntry): ModelConfig = settings.modelConfig(entry)

    fun setConfig(entry: CatalogEntry, config: ModelConfig) {
        val old = settings.modelConfig(entry)
        settings.setModelConfig(entry.id, config)
        // A different device means loading the model again.
        if (old.accelerator != config.accelerator) {
            manager.forgetGpuFailure(entry)
            viewModelScope.launch { manager.unload(entry); host.prepare() }
        }
    }

    fun send(text: String, attachments: List<PendingAttachment> = emptyList()) {
        val entry = host.selected.value ?: return
        if (_busy.value || (text.isBlank() && attachments.isEmpty())) return
        var c = _conversation.value
        val msgId = newId()
        val images = attachments.filter { it.kind == PendingAttachment.Kind.Image }.mapIndexed { i, a ->
            store.saveAttachment(c.taskId, c.id, "$msgId-$i.${extension(a.mime)}", a.bytes)
        }
        val audio = attachments.filter { it.kind == PendingAttachment.Kind.Audio }.mapIndexed { i, a ->
            store.saveAttachment(c.taskId, c.id, "$msgId-a$i.wav", a.bytes)
        }
        val videos = attachments.filter { it.kind == PendingAttachment.Kind.Video }.mapIndexed { i, a ->
            VideoRecord(
                name = a.name,
                frames = a.frames.mapIndexed { f, jpeg -> store.saveAttachment(c.taskId, c.id, "$msgId-v$i-$f.jpg", jpeg) },
                audio = a.audio?.let { store.saveAttachment(c.taskId, c.id, "$msgId-v$i.wav", it) },
                durationMs = a.durationMs,
            )
        }
        val files = attachments.filter { it.kind == PendingAttachment.Kind.Text }.mapIndexed { i, a ->
            FileRecord(a.name, store.saveAttachment(c.taskId, c.id, "$msgId-f$i.txt", a.bytes))
        }
        val user = ChatMessageRecord(
            id = msgId, role = MessageRole.User, text = text.trim(), images = images, audio = audio, videos = videos, files = files,
            skill = _skill.value?.takeIf { canUse(it, entry) }?.name,
        )
        _skill.value = null
        c = c.copy(
            modelId = entry.id,
            title = if (c.messages.none { it.role == MessageRole.User }) titleFrom(text.ifBlank { attachments.first().name }) else c.title,
            messages = c.messages + user,
            updatedAt = nowMs(),
        )
        _conversation.value = c
        persist()
        job = viewModelScope.launch {
            _busy.value = true
            try {
                respond(entry)
            } finally {
                _busy.value = false
                persist()
            }
        }
    }

    /** Answers the last user message again: what came after it is dropped and the model runs anew. */
    fun regenerate() {
        val entry = host.selected.value ?: return
        if (_busy.value) return
        val c = _conversation.value
        val lastUser = c.messages.indexOfLast { it.role == MessageRole.User }
        if (lastUser < 0) return
        _conversation.value = c.copy(messages = c.messages.take(lastUser + 1), updatedAt = nowMs())
        restartTurn(entry)
    }

    /**
     * Replaces the user message [messageId] (its attachments stay) with [text], drops everything
     * after it and answers again.
     */
    fun editAndResend(messageId: String, text: String) {
        val entry = host.selected.value ?: return
        if (_busy.value || text.isBlank()) return
        val c = _conversation.value
        val i = c.messages.indexOfFirst { it.id == messageId && it.role == MessageRole.User }
        if (i < 0) return
        val old = c.messages[i]
        val firstUser = c.messages.take(i).none { it.role == MessageRole.User }
        // a title still made from the first message follows the edit; one the user chose stays
        val title = if (firstUser && c.title == titleFrom(old.text)) titleFrom(text) else c.title
        _conversation.value = c.copy(
            title = title, updatedAt = nowMs(),
            messages = c.messages.take(i) + old.copy(id = newId(), text = text.trim(), createdAt = nowMs()),
        )
        persist()
        restartTurn(entry)
    }

    /** After a failure on the GPU: loads the model on the CPU and answers again. */
    fun switchToCpuAndRetry() {
        val e = host.selected.value ?: return
        if (config(e).accelerator == Accelerator.Cpu) { regenerate(); return }
        setConfig(e, config(e).copy(accelerator = Accelerator.Cpu))
        viewModelScope.launch {
            kotlinx.coroutines.withTimeoutOrNull(5_000) { host.readiness.first { it !is ModelHost.Readiness.Ready } }
            val r = host.readiness.first { it is ModelHost.Readiness.Ready || it is ModelHost.Readiness.Failed }
            if (r is ModelHost.Readiness.Ready) regenerate()
        }
    }

    /** The conversation as Markdown, for export. */
    fun exportMarkdown(): String = buildString {
        val c = _conversation.value
        append("# ").append(c.title).append("\n\n")
        c.modelId?.let { append("_").append(host.models.value.firstOrNull { m -> m.id == it }?.displayName ?: it).append("_\n\n") }
        for (m in c.messages) {
            when (m.role) {
                MessageRole.User -> append("**You:** ").append(m.text).append("\n\n")
                MessageRole.Assistant -> if (m.text.isNotBlank()) append("**Assistant:** ").append(m.text).append("\n\n")
                MessageRole.Tool -> append("> Tool ").append(m.toolName ?: "result").append(": ").append(m.text.take(400).replace("\n", " ")).append("\n\n")
                MessageRole.Info -> append("_").append(m.text).append("_\n\n")
            }
        }
    }.trimEnd() + "\n"

    /** Deletes the conversation on screen and starts a new one. */
    fun deleteCurrent() {
        val c = _conversation.value
        stop()
        if (c.messages.any { it.role == MessageRole.User }) store.delete(c.taskId, c.id)
        _conversation.value = Conversation(taskId = feature.taskId)
        refreshHistory()
    }

    private fun restartTurn(entry: CatalogEntry) {
        job = viewModelScope.launch {
            _busy.value = true
            try {
                // the runtime's cached turns no longer match the conversation
                runCatching { engines.client.resetSession(sessionId(entry)) }
                respond(entry)
            } finally {
                _busy.value = false
                persist()
            }
        }
    }

    /** Whether [entry] is told how to make files in this conversation (see [WorkspacePrompts.mayWantFile]). */
    private fun makesFiles(entry: CatalogEntry): Boolean {
        val f = files ?: return false
        if (!settings.settings.value.createFiles || context(entry) < MIN_FILES_CONTEXT) return false
        val c = _conversation.value
        return f.hasFiles(c.id) || c.messages.any { it.role == MessageRole.User && WorkspacePrompts.mayWantFile(it.text) }
    }

    private fun context(entry: CatalogEntry): Int {
        val most = files?.maxContext ?: ModelManager.MAX_CONTEXT
        return (entry.defaults.maxContext ?: ModelManager.MAX_CONTEXT).coerceAtMost(most)
    }

    /**
     * Produces the answer(s) to the conversation as it stands. A model that calls tools gets the
     * enabled skills (load_skill, run_js, run_intent) and, once the chat has files, the tools to
     * read and change them, and runs the tool loop for up to [MAX_TOOL_STEPS] steps; a skill
     * picked with / comes with its instructions, for any model.
     */
    protected open suspend fun respond(entry: CatalogEntry) {
        val repo = skills
        val tools = toolbox
        val asked = _conversation.value.messages.lastOrNull { it.role == MessageRole.User }
        val picked = asked?.skill?.let { name -> repo?.find(name) }
        val makesFiles = makesFiles(entry)
        val callsTools = entry.has(Capability.TOOLS)
        val conversationId = _conversation.value.id
        val aboutFiles = makesFiles && (files?.hasFiles(conversationId) == true || WorkspacePrompts.reminder(asked?.text.orEmpty()) != null)
        val offered = if (callsTools) (tools?.offered(asked?.text.orEmpty(), aboutFiles).orEmpty() + listOfNotNull(picked)).distinctBy { it.name } else emptyList()
        val withSkills = repo != null && tools != null && offered.isNotEmpty()
        repeat(MAX_TOOL_STEPS) {
            val fileTools = if (callsTools && makesFiles && files?.hasFiles(conversationId) == true) WorkspacePrompts.tools else emptyList()
            val system = listOfNotNull(
                if (withSkills) tools!!.systemPrompt(offered, fileTools.map { it.name }) else null,
                WorkspacePrompts.system.takeIf { makesFiles },
                WorkspacePrompts.TOOLS_NOTE.takeIf { fileTools.isNotEmpty() },
                picked?.let { SkillPrompts.picked(it, tools = withSkills) },
            ).joinToString("\n\n")
            val answer = stream(entry, tools = (if (withSkills) tools!!.specs else emptyList()) + fileTools, extraSystem = system, makesFiles = makesFiles) ?: return
            if (answer.toolCalls.isEmpty()) return
            for (call in answer.toolCalls) {
                val f = if (makesFiles) files?.tool(conversationId, call.name, call.argumentsJson) else null
                if (f != null) {
                    add(
                        ChatMessageRecord(
                            role = MessageRole.Tool, text = f.text, toolCallId = call.id, toolName = call.name,
                            card = ToolCard(title = f.title), outputs = listOfNotNull(f.output),
                        ),
                    )
                    continue
                }
                val r = tools?.call(call.name, call.argumentsJson) ?: ToolResult("""{"error":"no such tool"}""")
                add(ChatMessageRecord(role = MessageRole.Tool, text = r.text, toolCallId = call.id, toolName = call.name, card = r.card))
            }
        }
        add(ChatMessageRecord(role = MessageRole.Info, text = "Stopped after $MAX_TOOL_STEPS tool steps."))
    }

    /**
     * Streams one assistant message into the conversation and returns it when done (null when
     * stopped before anything came, or on error).
     */
    protected suspend fun stream(
        entry: CatalogEntry,
        tools: List<com.bitlakelab.cavs.mesh.ToolSpec> = emptyList(),
        extraSystem: String? = null,
        /** Send only the last user message. */
        lastTurnOnly: Boolean = false,
        /** When the GPU fails under the model, load it on the CPU and answer again, once. */
        onCpuIfGpuFails: Boolean = true,
        /** When the runtime will not load the model until it is converted again, convert it and answer again, once. */
        reconvertIfAsked: Boolean = true,
        /** The files in the answer are saved, and there is room for a long one. */
        makesFiles: Boolean = false,
    ): ChatMessageRecord? {
        val config = settings.modelConfig(entry).let { c ->
            // a page does not fit the default answer; a limit the user set stays
            if (makesFiles && c.maxTokens == SettingsRepository.defaultConfig(entry).maxTokens) c.copy(maxTokens = maxOf(c.maxTokens, minOf(FILE_TOKENS, context(entry) / 2))) else c
        }
        val system = listOf(config.systemPrompt.ifBlank { feature.defaultSystemPrompt }, extraSystem.orEmpty())
            .filter { it.isNotBlank() }.joinToString("\n\n")
        val c = _conversation.value
        val history = if (lastTurnOnly) listOfNotNull(c.messages.lastOrNull { it.role == MessageRole.User })
            else ChatFiles.compact(c.messages, maxChars = context(entry) * 3 / 2)
        val messages = ChatRequests.messages(
            if (makesFiles) reminded(history) else history, system, store::read,
            images = support.supports(entry, Capability.IMAGE), audio = support.supports(entry, Capability.AUDIO),
        )
        val request = ChatRequests.request(
            messages, config, session = sessionId(entry), tools = tools,
            reasoning = config.thinking && entry.has(com.bitlakelab.cavchat.catalog.Capability.THINKING),
        )
        val answer = ChatMessageRecord(role = MessageRole.Assistant)
        upsert(answer, c.id)
        var current = answer
        try {
            engines.client.run(entry.model, request).collect { u ->
                current = when (u) {
                    is RunUpdate.Text -> current.copy(text = u.soFar)
                    is RunUpdate.Done -> current.doneWith(u)
                }
                if (makesFiles && u is RunUpdate.Text) files?.writing(c.id, u.soFar)
                if (makesFiles && u is RunUpdate.Done) current = withFiles(current, c.id)
                upsert(current, c.id)
            }
            return current
        } catch (e: CancellationException) {
            if (makesFiles) current = withFiles(current, c.id)
            upsert(current.copy(finishReason = "cancelled"), c.id)
            throw e
        } catch (t: Throwable) {
            files?.abandoned()
            if (reconvertIfAsked && manager.mustReconvert(entry, t)) {
                // converted again from what is on the device (the screen shows its progress), then the answer again
                _conversation.update { cv -> if (cv.id != c.id) cv else cv.copy(messages = cv.messages.filterNot { it.id == answer.id }) }
                host.prepare()
                val ready = host.readiness.first { it is ModelHost.Readiness.Ready || it is ModelHost.Readiness.Failed }
                if (ready is ModelHost.Readiness.Ready) return stream(entry, tools, extraSystem, lastTurnOnly, onCpuIfGpuFails, reconvertIfAsked = false, makesFiles = makesFiles)
                upsert(current.copy(error = (ready as ModelHost.Readiness.Failed).message), c.id)
                return null
            }
            if (onCpuIfGpuFails && manager.fellBackFromGpu(entry, t)) {
                // the answer again, from the start, on the CPU; the screen says why
                _conversation.update { cv -> if (cv.id != c.id) cv else cv.copy(messages = cv.messages.filterNot { it.id == answer.id }) }
                host.prepare()
                val ready = host.readiness.first { it is ModelHost.Readiness.Ready || it is ModelHost.Readiness.Failed }
                if (ready is ModelHost.Readiness.Ready) return stream(entry, tools, extraSystem, lastTurnOnly, onCpuIfGpuFails = false, reconvertIfAsked = reconvertIfAsked, makesFiles = makesFiles)
                upsert(current.copy(error = ModelManager.describe(t) + " — and on the CPU: " + (ready as ModelHost.Readiness.Failed).message), c.id)
                return null
            }
            val lastUser = c.messages.lastOrNull { it.role == MessageRole.User }
            val media = buildList {
                if (lastUser?.images?.isNotEmpty() == true || lastUser?.videos?.isNotEmpty() == true) add(Capability.IMAGE)
                if (lastUser?.audio?.isNotEmpty() == true || lastUser?.videos?.any { it.audio != null } == true) add(Capability.AUDIO)
            }
            if (media.isNotEmpty() && RuntimeSupport.isUnsupported(t)) {
                media.forEach { support.markUnsupported(entry.id, it) }
                val what = media.joinToString(" and ") { if (it == Capability.IMAGE) "images" else "audio" }
                upsert(current.copy(error = "${entry.displayName} does not take $what on this runtime yet: not supported by this model yet. (${ModelManager.describe(t)})"), c.id)
            } else {
                upsert(current.copy(error = ModelManager.describe(t)), c.id)
            }
            return null
        }
    }

    /** [history] with the last message saying how its file is written, when it asks for one ([WorkspacePrompts.reminder]). */
    private fun reminded(history: List<ChatMessageRecord>): List<ChatMessageRecord> {
        val i = history.lastIndex
        val m = history.lastOrNull()?.takeIf { it.role == MessageRole.User } ?: return history
        val note = WorkspacePrompts.reminder(m.text) ?: return history
        return history.toMutableList().also { it[i] = m.copy(text = m.text + "\n\n($note)") }
    }

    /** [m] with the files its text holds saved; none when its conversation is no longer the one on screen. */
    private fun withFiles(m: ChatMessageRecord, conversationId: String): ChatMessageRecord {
        val f = files ?: return m
        if (_conversation.value.id != conversationId) return m
        val failed = mutableListOf<String>()
        val asked = _conversation.value.messages.lastOrNull { it.role == MessageRole.User }?.text.orEmpty()
        val text = WorkspacePrompts.askedType(asked)?.takeIf { m.finishReason == "stop" }?.let { FileBlocks.adopt(m.text, it) } ?: m.text
        val made = f.written(conversationId, text) { failed += it }
        return m.copy(text = text, outputs = made, error = m.error ?: failed.takeIf { it.isNotEmpty() }?.joinToString("\n"))
    }

    /** Puts [m] in the conversation; with [inConversation], only while that conversation is still the one on screen. */
    protected fun upsert(m: ChatMessageRecord, inConversation: String? = null) {
        _conversation.update { c ->
            if (inConversation != null && c.id != inConversation) return@update c
            val i = c.messages.indexOfFirst { it.id == m.id }
            c.copy(messages = if (i < 0) c.messages + m else c.messages.toMutableList().also { it[i] = m }, updatedAt = nowMs())
        }
    }

    protected fun add(m: ChatMessageRecord) = upsert(m)

    fun stop() {
        job?.cancel()
    }

    open fun newChat() {
        stop()
        persist()
        val old = _conversation.value
        host.selected.value?.let { e -> viewModelScope.launch { runCatching { engines.client.resetSession(sessionId(e, old)) } } }
        _conversation.value = Conversation(taskId = feature.taskId)
        refreshHistory()
    }

    /** Opens a saved conversation; [taskId] is its folder (a former tool's conversations open here too). */
    fun open(id: String, taskId: String = feature.taskId) {
        stop()
        persist()
        store.load(taskId, id)?.let { c ->
            _conversation.value = c
            c.modelId?.let { m -> if (host.models.value.any { it.id == m }) host.select(m) }
        }
    }

    fun delete(id: String) {
        store.delete(feature.taskId, id)
        if (_conversation.value.id == id) _conversation.value = Conversation(taskId = feature.taskId)
        refreshHistory()
    }

    fun clearHistory() {
        store.clear(feature.taskId)
        _conversation.value = Conversation(taskId = feature.taskId)
        refreshHistory()
    }

    fun readMedia(path: String): ByteArray? = store.read(path)

    override fun rename(title: String) {
        val t = title.trim().takeIf { it.isNotEmpty() } ?: return
        _conversation.update { it.copy(title = t) }
        persist()
    }

    override fun setPinned(pinned: Boolean) {
        _conversation.update { it.copy(pinned = pinned) }
        persist()
    }

    /** The history deleted the conversation on screen: nothing of it is written again. */
    override fun deleted() {
        stop()
        _conversation.value = Conversation(taskId = feature.taskId)
        refreshHistory()
    }

    override fun onCleared() {
        files?.stopServer()
        store.sessions.detach(this)
        super.onCleared()
    }

    protected fun sessionId(entry: CatalogEntry, c: Conversation = _conversation.value) = "${feature.taskId}:${c.id}:${entry.id}"

    private fun persist() {
        val c = _conversation.value
        if (c.messages.any { it.role == MessageRole.User }) {
            runCatching { store.save(c) }
            refreshHistory()
        }
    }

    private fun refreshHistory() {
        _history.value = runCatching { store.list(feature.taskId) }.getOrDefault(emptyList())
    }

    private fun extension(mime: String) = when (mime) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> "jpg"
    }

    companion object {
        const val MAX_TOOL_STEPS = 6

        /** The most tokens an answer with files may take, unless the user set another limit. */
        const val FILE_TOKENS = 8192

        /** Under this context a page and its instructions do not fit. */
        const val MIN_FILES_CONTEXT = 4096

        /** How long `--cavchat-update=1` waits for the runtime to say the model has an update. */
        const val LAUNCH_UPDATE_WAIT_MS = 30_000L

        fun acceleratorLabel(a: Accelerator) = when (a) {
            Accelerator.Auto -> "Auto"
            Accelerator.Cpu -> "CPU"
            Accelerator.Gpu -> "GPU"
        }
    }
}
