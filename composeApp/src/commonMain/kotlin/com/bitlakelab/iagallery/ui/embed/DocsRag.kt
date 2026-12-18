package com.bitlakelab.iagallery.ui.embed

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.Capability
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.feature.chat.ChatRequests
import com.bitlakelab.iagallery.feature.chat.RunUpdate
import com.bitlakelab.iagallery.feature.chat.run
import com.bitlakelab.iagallery.feature.embed.Chunker
import com.bitlakelab.iagallery.feature.embed.EmbedPrompts
import com.bitlakelab.iagallery.feature.embed.Embedder
import com.bitlakelab.iagallery.feature.embed.EmbeddingIndex
import com.bitlakelab.iagallery.feature.embed.Hit
import com.bitlakelab.iagallery.feature.embed.IndexItem
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.platform.PickKind
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.platform.rememberFilePicker
import com.bitlakelab.iagallery.settings.SettingsRepository
import com.bitlakelab.iagallery.tasks.TaskId
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.models.ModelGate
import com.bitlakelab.iagallery.ui.models.ModelSelectorChip
import com.bitlakelab.iagallery.ui.models.downloadStarter
import com.bitlakelab.iagallery.ui.models.rememberDownloadFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.TimeSource

/** What retrieval-augmented answering needs from a document set: titles and texts. */
data class SourceDoc(val name: String, val title: String, val text: String)

object DocsRag {
    /** The passages, numbered, and the question, for the answering model. */
    fun prompt(question: String, passages: List<IndexItem>): String = buildString {
        appendLine("Passages:")
        passages.forEachIndexed { i, p -> appendLine("[${i + 1}] (${p.label}) ${p.text}") }
        appendLine()
        append("Question: ").append(question)
    }

    const val SYSTEM =
        "You answer questions about laboratory biosafety using only the numbered passages you are given. " +
            "Cite the passages you use as [1], [2]. If the passages do not answer the question, say that the documents do not cover it. " +
            "Be brief."

    /** The title of a Markdown document: its first heading, else the file name. */
    fun title(name: String, text: String): String =
        text.lineSequence().firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim()
            ?: name.substringBeforeLast('.')

    /** Passages of a document, each under its nearest heading (kept in the label). */
    fun passages(doc: SourceDoc, size: Int = 700): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var heading = doc.title
        val body = StringBuilder()
        fun flush() {
            if (body.isNotBlank()) Chunker.chunks(body.toString(), size).forEach { out += "${doc.title}: $heading".removeSuffix(": ${doc.title}") to it }
            body.clear()
        }
        doc.text.lineSequence().forEach { line ->
            when {
                line.startsWith("# ") -> Unit
                line.startsWith("## ") -> { flush(); heading = line.removePrefix("## ").trim() }
                else -> body.appendLine(line)
            }
        }
        flush()
        return out
    }
}

/**
 * Gallery's Biosafety Docs: documents are split into passages and embedded on the device
 * (EmbeddingGemma); a question is embedded, the closest passages are retrieved and an LLM on the
 * device answers from them, citing them. Ships with four short biosafety documents; text and
 * Markdown files can be added.
 */
class DocsRagViewModel(
    initialModelId: String?,
    private val embedder: Embedder,
    private val engines: EngineManager,
    manager: ModelManager,
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
    platform: Platform,
    private val readResource: suspend (String) -> ByteArray,
    launch: LaunchRequests? = null,
) : ViewModel() {
    // any model that embeds text retrieves: EmbeddingGemma 300M (listed for this task) or 2
    private val retriever: (CatalogEntry) -> Boolean = { it.has(Capability.EMBED) && !it.isSystem }
    // the route's model is the one of these hosts whose list has it (the catalog may load later)
    val embedHost = ModelHost(listOf(TaskId.BIOSAFETY_DOCS), initialModelId, manager, catalog, settings, viewModelScope, retriever)
    val llmHost = ModelHost(listOf(TaskId.LLM_CHAT), initialModelId, manager, catalog, settings, viewModelScope)
    private val index = EmbeddingIndex(platform.dataDir, "docs-rag")

    data class State(
        val docs: List<String> = emptyList(),
        val question: String = "",
        val passages: List<Hit> = emptyList(),
        val answer: String = "",
        val answering: Boolean = false,
        val working: String? = null,
        val retrieveMs: Long? = null,
        val decode: String? = null,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State(docs = docNames()))
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            launch?.catalogReady?.first { it }
            val r = embedHost.readiness.first { it is ModelHost.Readiness.Ready || it is ModelHost.Readiness.NeedsDownload }
            if (r is ModelHost.Readiness.NeedsDownload && launch?.autoDownload == true) embedHost.prepare()
            embedHost.readiness.first { it is ModelHost.Readiness.Ready }
            if (index.items.isEmpty()) indexBundled()
            launch?.takePrompt(TaskId.BIOSAFETY_DOCS)?.let { q ->
                if (launch.autoDownload && llmHost.readiness.first { it !is ModelHost.Readiness.NoModel } is ModelHost.Readiness.NeedsDownload) llmHost.prepare()
                setQuestion(q)
                ask()
            }
        }
    }

    private fun docNames() = index.items.mapNotNull { it.source }.distinct()

    fun setQuestion(q: String) = _state.update { it.copy(question = q) }

    /** Indexes the documents that ship with the feature, replacing what was there. */
    fun loadBundled() {
        viewModelScope.launch { indexBundled() }
    }

    private suspend fun indexBundled() {
        val docs = BUNDLED.mapNotNull { name ->
            runCatching { readResource("files/biosafety/$name").decodeToString() }.getOrNull()?.let { SourceDoc(name, DocsRag.title(name, it), it) }
        }
        index.clear()
        addDocs(docs)
    }

    fun addPicked(name: String, bytes: ByteArray) {
        val ext = name.substringAfterLast('.').lowercase()
        if (ext !in setOf("txt", "md", "markdown", "csv", "json", "html")) {
            _state.update { it.copy(error = "Text and Markdown files only: $name is not one (PDF text is not read yet).") }
            return
        }
        val text = bytes.decodeToString()
        viewModelScope.launch { addDocs(listOf(SourceDoc(name, DocsRag.title(name, text), text))) }
    }

    private suspend fun addDocs(docs: List<SourceDoc>) {
        val entry = embedHost.selected.value ?: return
        try {
            embedHost.readiness.first { it is ModelHost.Readiness.Ready }
            val start = TimeSource.Monotonic.markNow()
            var count = 0
            docs.forEach { d ->
                _state.update { it.copy(working = "Embedding ${d.title}", error = null) }
                val passages = DocsRag.passages(d)
                val vectors = embedder.texts(entry, passages.map { (label, text) -> EmbedPrompts.document(text, label) })
                index.remove { it.source == d.name }
                index.add(entry.model, passages.mapIndexed { i, (label, text) ->
                    IndexItem(Random.nextLong().toULong().toString(16), label, text = text, source = d.name, vector = vectors[i].toList())
                })
                count += passages.size
            }
            println("IAG docs: ${docs.size} documents, $count passages embedded in ${start.elapsedNow().inWholeMilliseconds} ms")
            _state.update { it.copy(docs = docNames(), working = null) }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            _state.update { it.copy(working = null, error = ModelManager.describe(t)) }
        }
    }

    fun removeDoc(name: String) {
        index.remove { it.source == name }
        _state.update { it.copy(docs = docNames()) }
    }

    fun stop() {
        job?.cancel()
    }

    fun ask() {
        val embed = embedHost.selected.value ?: return
        val q = _state.value.question.trim()
        if (q.isEmpty() || index.items.isEmpty()) return
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(passages = emptyList(), answer = "", decode = null, error = null, working = "Retrieving") }
            try {
                embedHost.readiness.first { it is ModelHost.Readiness.Ready }
                index.ensureModel(embed.model) { item ->
                    item.text?.let { embedder.texts(embed, listOf(EmbedPrompts.document(it, item.label))).first() }
                }
                val start = TimeSource.Monotonic.markNow()
                val v = embedder.texts(embed, listOf(EmbedPrompts.query(q))).first()
                val hits = index.search(v, limit = TOP_K)
                val ms = start.elapsedNow().inWholeMilliseconds
                println("IAG docs: \"$q\" -> ${hits.joinToString { "${it.item.label}=${(it.score * 1000).roundToInt() / 1000.0}" }} in $ms ms")
                _state.update { it.copy(passages = hits, retrieveMs = ms, working = null) }

                val llm = llmHost.selected.value
                if (llm == null || llmHost.readiness.value is ModelHost.Readiness.NeedsDownload || llmHost.readiness.value is ModelHost.Readiness.NoModel) {
                    _state.update { it.copy(error = "Download an answer model to get a written answer; the passages above are what it would read.") }
                    return@launch
                }
                _state.update { it.copy(answering = true) }
                val ready = llmHost.readiness.first { it is ModelHost.Readiness.Ready || it is ModelHost.Readiness.Failed }
                if (ready is ModelHost.Readiness.Failed) {
                    _state.update { it.copy(error = "${llm.displayName} could not be loaded: ${ready.message}") }
                    return@launch
                }
                val config = settings.modelConfig(llm)
                val request = ChatRequests.request(
                    listOf(
                        ChatMessage(Role.System, listOf(Part.Text(SYSTEM))),
                        ChatMessage(Role.User, listOf(Part.Text(DocsRag.prompt(q, hits.map { it.item })))),
                    ),
                    config.copy(maxTokens = minOf(config.maxTokens, 1024)), session = null, reasoning = false,
                )
                engines.client.run(llm.model, request).collect { u ->
                    when (u) {
                        is RunUpdate.Text -> _state.update { it.copy(answer = u.soFar) }
                        is RunUpdate.Done -> _state.update {
                            it.copy(
                                answer = u.response.text.ifEmpty { it.answer },
                                decode = "${(u.stats.decodeTps * 10).roundToInt() / 10.0} tok/s · ${llm.displayName}",
                            )
                        }
                    }
                }
                println("IAG docs answer: ${_state.value.answer.replace('\n', ' ').take(400)}")
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                _state.update { it.copy(working = null, error = ModelManager.describe(t)) }
            } finally {
                _state.update { it.copy(answering = false, working = null) }
            }
        }
    }

    companion object {
        const val TOP_K = 4
        val SYSTEM = DocsRag.SYSTEM
        val BUNDLED = listOf("biosafety-levels.md", "biological-safety-cabinets.md", "decontamination.md", "spills-and-exposures.md")
    }
}

@Composable
fun DocsRagScreen(vm: DocsRagViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val pick = rememberFilePicker(PickKind.Document) { f -> vm.addPicked(f.name, f.bytes) }
    val llmReadiness by vm.llmHost.readiness.collectAsStateWithLifecycle()
    val llm by vm.llmHost.selected.collectAsStateWithLifecycle()
    val manager = koinInject<ModelManager>()
    val download = rememberDownloadFlow(remember(manager) { downloadStarter(manager) })
    Scaffold(
        topBar = {
            GalleryTopBar(
                "Biosafety Docs", onBack = onBack,
                below = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ModelSelectorChip(vm.embedHost, compact = true)
                        Text(" + ", style = MaterialTheme.typography.labelMedium)
                        ModelSelectorChip(vm.llmHost, compact = true)
                    }
                },
                actions = {
                    IconButton(onClick = pick) { Icon(Icons.Outlined.NoteAdd, "Add a document") }
                    IconButton(onClick = vm::loadBundled) { Icon(Icons.Outlined.RestartAlt, "Use the bundled documents") }
                },
            )
        },
    ) { p ->
        Box(Modifier.fillMaxSize().padding(p).centeredContent()) {
            ModelGate(vm.embedHost, onOpenModels) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        s.docs.forEach { d ->
                            AssistChip(onClick = {}, label = { Text(d.substringBeforeLast('.')) }, leadingIcon = { Icon(Icons.Outlined.Description, null) })
                        }
                    }
                    if (llmReadiness is ModelHost.Readiness.NeedsDownload) llm?.let { e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Answers need ${e.displayName}.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = { download(e) }) { Text("Download") }
                        }
                    }
                    com.bitlakelab.iagallery.ui.common.EnterSendTextField(
                        s.question, vm::setQuestion, onSend = vm::ask, canSend = !s.answering && s.working == null && s.docs.isNotEmpty(),
                        label = { Text("Ask the documents") },
                        placeholder = { Text("How long should biological waste be autoclaved?") }, minLines = 2, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::ask, enabled = !s.answering && s.working == null && s.docs.isNotEmpty()) { Text("Ask") }
                        if (s.answering) OutlinedButton(onClick = vm::stop) { Text("Stop") }
                    }
                    s.working?.let { w -> LinearProgressIndicator(Modifier.fillMaxWidth()); Text(w, style = MaterialTheme.typography.labelMedium) }
                    s.error?.let { Banner(it, kind = BannerKind.Warning) }
                    if (s.answer.isNotEmpty() || s.answering) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Answer", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(s.answer.ifEmpty { "…" })
                                s.decode?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                            }
                        }
                    }
                    if (s.passages.isNotEmpty()) {
                        Text("Passages (retrieved in ${s.retrieveMs} ms)", style = MaterialTheme.typography.labelLarge)
                        s.passages.forEachIndexed { i, h ->
                            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                                Column(Modifier.padding(12.dp)) {
                                    Text("[${i + 1}] ${h.item.label} · ${(h.score * 1000).roundToInt() / 1000.0}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                    Text(h.item.text.orEmpty().take(400) + if ((h.item.text?.length ?: 0) > 400) "…" else "", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
