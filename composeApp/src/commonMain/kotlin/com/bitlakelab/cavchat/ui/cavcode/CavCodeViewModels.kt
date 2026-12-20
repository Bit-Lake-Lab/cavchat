@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.bitlakelab.cavchat.ui.cavcode

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.cavcode.CavCodeRemote
import com.bitlakelab.cavchat.cavcode.HostsState
import com.bitlakelab.cavchat.cavcode.RemoteHost
import com.bitlakelab.cavchat.cavcode.RemoteHostHandle
import com.bitlakelab.cavchat.cavcode.api.AgentInfo
import com.bitlakelab.cavchat.cavcode.api.CavCodeApiException
import com.bitlakelab.cavchat.cavcode.api.FormInfo
import com.bitlakelab.cavchat.cavcode.api.ModelInfo
import com.bitlakelab.cavchat.cavcode.api.ModelRef
import com.bitlakelab.cavchat.cavcode.api.PermissionRequest
import com.bitlakelab.cavchat.cavcode.api.Project
import com.bitlakelab.cavchat.cavcode.api.RemoteEvent
import com.bitlakelab.cavchat.cavcode.api.SessionInfo
import com.bitlakelab.cavchat.cavcode.api.SessionReducer
import com.bitlakelab.cavchat.cavcode.api.SessionView
import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.RemoteCrypto
import com.bitlakelab.cavchat.cavcode.remote.ConnectionPath
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import com.bitlakelab.cavchat.cavcode.remote.RemoteUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What a failed call to the computer says to the user. */
internal fun Throwable.userMessage(): String = when (this) {
    is RemoteUnavailable -> message ?: "Can't reach your computer right now."
    is CavCodeApiException -> when (status) {
        403 -> "CavCode doesn't allow that from another device."
        413 -> "That is too large to send to your computer."
        429 -> "Too many requests at once; try again in a moment."
        502, 503 -> "CavCode is starting or stopping on your computer; try again in a moment."
        else -> message ?: "CavCode answered $status."
    }
    else -> message ?: "Something went wrong."
}

/** The key's fingerprint, to compare with the one CavCode shows; null for a key that is not valid. */
internal suspend fun fingerprintOf(host: RemoteHost): String? =
    runCatching { RemoteCrypto.fingerprint(B64Url.decode(host.publicKey)) }.getOrNull()

/** The CavCode entry: sign-in, then the account's computers. */
class CavCodeHostsViewModel(private val remote: CavCodeRemote, val account: AccountManager) : ViewModel() {
    val hosts: StateFlow<HostsState> = remote.state
    val accountState: StateFlow<AccountState> = account.state

    private val _fingerprints = MutableStateFlow<Map<String, String>>(emptyMap())
    val fingerprints: StateFlow<Map<String, String>> = _fingerprints.asStateFlow()

    init {
        viewModelScope.launch {
            account.state.collect { if (it is AccountState.SignedIn) refresh() }
        }
        viewModelScope.launch {
            remote.state.collect { s ->
                val known = _fingerprints.value
                val next = s.hosts.associate { h -> h.id to (known[h.id] ?: fingerprintOf(h) ?: "") }
                _fingerprints.value = next
            }
        }
        // the list changes as computers turn remote on and off: read it again now and then
        viewModelScope.launch {
            while (isActive) {
                delay(30_000)
                if (account.state.value is AccountState.SignedIn) remote.refresh()
            }
        }
        // and the account's computers on this network join it while it shows (DIRECT.md §5.3)
        remote.watchNearby()
    }

    override fun onCleared() {
        remote.unwatchNearby()
    }

    fun refresh() {
        viewModelScope.launch { remote.refresh() }
    }
}

/** One computer: its projects and their sessions. */
class CavCodeHostViewModel(val hostId: String, private val remote: CavCodeRemote) : ViewModel() {
    data class UiState(
        val host: RemoteHost? = null,
        /** The host is not in the account's list (remote turned off before this screen opened). */
        val missing: Boolean = false,
        val fingerprint: String? = null,
        val version: String? = null,
        val projects: List<Project> = emptyList(),
        val project: Project? = null,
        val sessions: List<SessionInfo> = emptyList(),
        val running: Set<String> = emptySet(),
        val loading: Boolean = true,
        val creating: Boolean = false,
        val error: String? = null,
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val handle = MutableStateFlow<RemoteHostHandle?>(null)
    val connection: StateFlow<RemoteState> = handle
        .flatMapLatest { it?.connection?.state ?: flowOf(RemoteState.Connecting) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, RemoteState.Connecting)

    /** Which way the traffic goes: through CavChat, or directly (DIRECT.md §3.9). */
    val path: StateFlow<ConnectionPath> = handle
        .flatMapLatest { it?.connection?.path ?: flowOf(ConnectionPath.Relay) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ConnectionPath.Relay)

    init {
        viewModelScope.launch {
            val host = remote.find(hostId)
            if (host == null) {
                _ui.update { it.copy(missing = true, loading = false) }
                return@launch
            }
            val h = remote.acquire(host)
            handle.value = h
            _ui.update { it.copy(host = host, fingerprint = fingerprintOf(host)) }
            launch { h.connection.host.collect { now -> _ui.update { it.copy(host = now, fingerprint = fingerprintOf(now)) } } }
            launch { h.connection.events.collect { onEvent(RemoteEvent.of(it) ?: return@collect) } }
            launch { h.connection.state.collect { if (it is RemoteState.Connected) resync() } }
        }
    }

    private var resyncJob: Job? = null

    /** Reads what is there now: the host's version, projects, running sessions, the project's sessions. */
    fun resync() {
        val h = handle.value ?: return
        resyncJob?.cancel()
        resyncJob = viewModelScope.launch {
            try {
                val info = runCatching { h.api.info() }.getOrNull()
                val projects = h.api.projects()
                val running = h.api.active()
                val current = _ui.value.project?.let { p -> projects.firstOrNull { it.id == p.id } } ?: projects.firstOrNull()
                _ui.update { it.copy(version = info?.version ?: it.version, projects = projects, project = current, running = running, error = null) }
                loadSessions(h, current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.userMessage()) }
            }
        }
    }

    private suspend fun loadSessions(h: RemoteHostHandle, project: Project?) {
        if (project == null) {
            _ui.update { it.copy(sessions = emptyList(), loading = false) }
            return
        }
        val page = h.api.sessions(project.canonical)
        _ui.update { if (it.project?.id == project.id) it.copy(sessions = page.data, loading = false) else it }
    }

    fun selectProject(p: Project) {
        val h = handle.value ?: return
        _ui.update { it.copy(project = p, sessions = emptyList(), loading = true) }
        viewModelScope.launch {
            try {
                loadSessions(h, p)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.userMessage()) }
            }
        }
    }

    /** Starts a session in the chosen project and gives its id to [onCreated]. */
    fun newSession(onCreated: (String) -> Unit) {
        val h = handle.value ?: return
        val project = _ui.value.project ?: return
        _ui.update { it.copy(creating = true, error = null) }
        viewModelScope.launch {
            try {
                val s = h.api.createSession(project.canonical)
                _ui.update { it.copy(creating = false, sessions = listOf(s) + it.sessions.filter { o -> o.id != s.id }) }
                onCreated(s.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(creating = false, error = e.userMessage()) }
            }
        }
    }

    fun retry() {
        handle.value?.connection?.retryNow()
    }

    fun dismissError() = _ui.update { it.copy(error = null) }

    private var refetch: Job? = null

    private fun onEvent(e: RemoteEvent) {
        when {
            e.type == "server.connected" -> resync()
            e.type == "session.execution.started" -> e.sessionId?.let { id -> _ui.update { it.copy(running = it.running + id) } }
            e.type.startsWith("session.execution.") -> e.sessionId?.let { id -> _ui.update { it.copy(running = it.running - id) } }
            e.type == "session.renamed" -> {
                val id = e.sessionId ?: return
                val title = (e.data["title"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                _ui.update { s -> s.copy(sessions = s.sessions.map { if (it.id == id) it.copy(title = title) else it }) }
            }
            e.type in setOf("session.created", "session.archived", "session.deleted", "project.updated") -> {
                // a short pause gathers a burst of these into one read
                refetch?.cancel()
                refetch = viewModelScope.launch {
                    delay(400)
                    resync()
                }
            }
        }
    }

    override fun onCleared() {
        handle.value?.let(remote::release)
    }
}

/** One CavCode session: the conversation, the composer, what waits for an answer. */
class CavCodeSessionViewModel(val hostId: String, val sessionId: String, private val remote: CavCodeRemote) : ViewModel() {
    data class UiState(
        val view: SessionView = SessionView(),
        val loading: Boolean = true,
        val missing: Boolean = false,
        val draft: String = "",
        val sending: Boolean = false,
        val agents: List<AgentInfo> = emptyList(),
        val models: List<ModelInfo> = emptyList(),
        val loadingOlder: Boolean = false,
        /** Requests and forms being answered (hidden until the host confirms). */
        val answering: Set<String> = emptySet(),
        val error: String? = null,
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val handle = MutableStateFlow<RemoteHostHandle?>(null)
    val connection: StateFlow<RemoteState> = handle
        .flatMapLatest { it?.connection?.state ?: flowOf(RemoteState.Connecting) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, RemoteState.Connecting)
    val host: StateFlow<RemoteHost?> = handle
        .flatMapLatest { it?.connection?.host ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            val host = remote.find(hostId)
            if (host == null) {
                _ui.update { it.copy(missing = true, loading = false) }
                return@launch
            }
            val h = remote.acquire(host)
            handle.value = h
            launch {
                h.connection.events.collect { envelope ->
                    val e = RemoteEvent.of(envelope) ?: return@collect
                    onEvent(e)
                }
            }
            launch { h.connection.state.collect { if (it is RemoteState.Connected) resync() } }
        }
    }

    private var resyncJob: Job? = null

    /** Reads the session again: info, newest messages, queue, pending requests and forms. */
    fun resync() {
        val h = handle.value ?: return
        resyncJob?.cancel()
        resyncJob = viewModelScope.launch {
            try {
                val info = h.api.session(sessionId)
                val page = h.api.messages(sessionId)
                val inbox = runCatching { h.api.inbox(sessionId) }.getOrDefault(emptyList())
                val permissions = runCatching { h.api.permissions(sessionId) }.getOrDefault(emptyList())
                val forms = runCatching { h.api.forms(sessionId) }.getOrDefault(emptyList())
                val running = runCatching { sessionId in h.api.active() }.getOrDefault(false)
                _ui.update { s ->
                    // keep the older pages already read in front of the newest page
                    val newest = page.data
                    val ids = newest.map { it.id }.toSet()
                    val first = newest.firstOrNull()?.time?.created
                    val keep = if (first == null) emptyList() else s.view.messages.filter { it.id !in ids && it.time.created < first }
                    s.copy(
                        loading = false,
                        view = SessionView(
                            info = info, messages = keep + newest, inbox = inbox, permissions = permissions, forms = forms,
                            running = running, older = if (keep.isEmpty()) page.cursor?.next else s.view.older,
                        ),
                        error = null,
                    )
                }
                loadPickers(h, info.location.directory)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CavCodeApiException) {
                _ui.update { it.copy(loading = false, missing = e.status == 404, error = if (e.status == 404) null else e.userMessage()) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.userMessage()) }
            }
        }
    }

    private suspend fun loadPickers(h: RemoteHostHandle, directory: String) {
        val agents = runCatching { h.api.agents(directory).filter { it.selectable } }.getOrDefault(emptyList())
        val models = runCatching { h.api.models(directory).filter { it.enabled } }.getOrDefault(emptyList())
        _ui.update { it.copy(agents = agents, models = models) }
    }

    fun loadOlder() {
        val h = handle.value ?: return
        val cursor = _ui.value.view.older ?: return
        if (_ui.value.loadingOlder) return
        _ui.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                val page = h.api.olderMessages(sessionId, cursor)
                _ui.update { s ->
                    val known = s.view.messages.map { it.id }.toSet()
                    s.copy(loadingOlder = false, view = s.view.copy(messages = page.data.filter { it.id !in known } + s.view.messages, older = page.cursor?.next))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(loadingOlder = false, error = e.userMessage()) }
            }
        }
    }

    fun setDraft(text: String) = _ui.update { it.copy(draft = text) }

    fun send() {
        val h = handle.value ?: return
        val text = _ui.value.draft.trim()
        if (text.isEmpty() || _ui.value.sending) return
        _ui.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            try {
                h.api.prompt(sessionId, text)
                _ui.update { it.copy(sending = false, draft = "") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(sending = false, error = e.userMessage()) }
            }
        }
    }

    fun stop() = act { it.api.interrupt(sessionId) }

    fun cancelQueued(inboxId: String) = act { it.api.cancelQueued(sessionId, inboxId) }

    fun reply(request: PermissionRequest, decision: String) {
        _ui.update { it.copy(answering = it.answering + request.id) }
        act(onFail = { _ui.update { it.copy(answering = it.answering - request.id) } }) {
            it.api.replyPermission(sessionId, request.id, decision)
            _ui.update { s -> s.copy(view = s.view.copy(permissions = s.view.permissions.filter { p -> p.id != request.id }), answering = s.answering - request.id) }
        }
    }

    fun answer(form: FormInfo, answer: Map<String, Any>) {
        _ui.update { it.copy(answering = it.answering + form.id) }
        act(onFail = { _ui.update { it.copy(answering = it.answering - form.id) } }) {
            it.api.replyForm(sessionId, form.id, answer)
            _ui.update { s -> s.copy(view = s.view.copy(forms = s.view.forms.filter { f -> f.id != form.id }), answering = s.answering - form.id) }
        }
    }

    fun dismiss(form: FormInfo) {
        _ui.update { it.copy(answering = it.answering + form.id) }
        act(onFail = { _ui.update { it.copy(answering = it.answering - form.id) } }) {
            it.api.dismissForm(sessionId, form.id)
            _ui.update { s -> s.copy(view = s.view.copy(forms = s.view.forms.filter { f -> f.id != form.id }), answering = s.answering - form.id) }
        }
    }

    fun selectAgent(agent: AgentInfo) = act {
        it.api.selectAgent(sessionId, agent.id)
        _ui.update { s -> s.copy(view = s.view.copy(info = s.view.info?.copy(agent = agent.id))) }
    }

    fun selectModel(model: ModelInfo) = act {
        it.api.selectModel(sessionId, model.ref)
        _ui.update { s -> s.copy(view = s.view.copy(info = s.view.info?.copy(model = ModelRef(model.id, model.providerID)))) }
    }

    fun retry() {
        handle.value?.connection?.retryNow()
    }

    fun dismissError() = _ui.update { it.copy(error = null) }

    private fun act(onFail: () -> Unit = {}, block: suspend (RemoteHostHandle) -> Unit) {
        val h = handle.value ?: return
        viewModelScope.launch {
            try {
                block(h)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFail()
                _ui.update { it.copy(error = e.userMessage()) }
            }
        }
    }

    private var staleJob: Job? = null

    private fun onEvent(e: RemoteEvent) {
        if (e.type == "server.connected") {
            resync()
            return
        }
        if (e.type == "agent.updated" || e.type == "model.updated") {
            val h = handle.value ?: return
            val dir = _ui.value.view.info?.location?.directory ?: return
            viewModelScope.launch { loadPickers(h, dir) }
            return
        }
        if (e.sessionId != sessionId) return
        _ui.update { it.copy(view = SessionReducer.apply(it.view, e)) }
        // a turn ended, or an event about something not read yet: read the session again
        val ended = e.type == "session.execution.succeeded" || e.type == "session.execution.failed" || e.type == "session.execution.interrupted"
        if (_ui.value.view.stale || ended) {
            staleJob?.cancel()
            staleJob = viewModelScope.launch {
                delay(if (ended) 300 else 800)
                resync()
            }
        }
    }

    override fun onCleared() {
        handle.value?.let(remote::release)
    }
}
