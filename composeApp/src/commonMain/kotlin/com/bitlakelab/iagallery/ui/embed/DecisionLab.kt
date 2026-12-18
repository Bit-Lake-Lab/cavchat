package com.bitlakelab.iagallery.ui.embed

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.feature.embed.EmbedPrompts
import com.bitlakelab.iagallery.feature.embed.Embedder
import com.bitlakelab.iagallery.feature.embed.cosine
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.settings.SettingsRepository
import com.bitlakelab.iagallery.tasks.TaskId
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.models.ModelGate
import com.bitlakelab.iagallery.ui.models.ModelSelectorChip
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** An option of a decision: its name and what it means (what gets embedded). */
data class DecisionOption(val label: String, val description: String)

enum class DecisionKind { Choice, Boolean, Score }

data class DecisionPreset(val name: String, val kind: DecisionKind, val options: List<DecisionOption>, val example: String)

object DecisionMath {
    /** Turns similarities into shares that sum to 1 (a softmax with [temperature]). */
    fun probabilities(scores: List<Float>, temperature: Float = TEMPERATURE): List<Float> {
        if (scores.isEmpty()) return emptyList()
        val top = scores.max()
        val e = scores.map { kotlin.math.exp((it - top) / temperature) }
        val sum = e.sum()
        return e.map { it / sum }
    }

    /** The expected value of a score schema whose options are numbers. */
    fun expected(labels: List<String>, probabilities: List<Float>): Float? {
        val values = labels.map { it.trim().toFloatOrNull() ?: return null }
        return values.zip(probabilities).sumOf { (v, p) -> (v * p).toDouble() }.toFloat()
    }

    /** Cosine similarities of EmbeddingGemma differ by hundredths; this spreads them. */
    const val TEMPERATURE = 0.02f
}

/**
 * Gallery's Decision Lab: a decision among options made with embeddings alone, no token
 * generated. The input and each option's description are embedded; the closest option wins.
 */
class DecisionLabViewModel(
    initialModelId: String?,
    private val embedder: Embedder,
    manager: ModelManager,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    launch: LaunchRequests? = null,
) : ViewModel() {
    val host = ModelHost(listOf(TaskId.DECISION_LAB), initialModelId, manager, catalog, settings, viewModelScope)

    data class Score(val option: DecisionOption, val score: Float, val probability: Float = 0f)
    data class State(
        val preset: DecisionPreset = PRESETS.first(),
        val options: List<DecisionOption> = PRESETS.first().options,
        val input: String = "",
        val scores: List<Score> = emptyList(),
        /** For a score schema: the expected score. */
        val expected: Float? = null,
        val ms: Long? = null,
        val busy: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val optionVectors = mutableMapOf<String, FloatArray>()

    init {
        launch?.takePrompt(TaskId.DECISION_LAB)?.let { p ->
            _state.update { it.copy(input = p) }
            viewModelScope.launch {
                launch.catalogReady.first { it }
                if (launch.autoDownload && host.readiness.first { it !is ModelHost.Readiness.NoModel } is ModelHost.Readiness.NeedsDownload) host.prepare()
                host.readiness.first { it is ModelHost.Readiness.Ready }
                decide()
            }
        }
    }

    fun usePreset(p: DecisionPreset) = _state.update { State(preset = p, options = p.options, input = it.input) }
    fun setInput(t: String) = _state.update { it.copy(input = t) }
    fun setOption(i: Int, o: DecisionOption) = _state.update { s -> s.copy(options = s.options.toMutableList().also { it[i] = o }, scores = emptyList(), expected = null) }
    fun addOption() = _state.update { it.copy(options = it.options + DecisionOption("", ""), scores = emptyList()) }
    fun removeOption(i: Int) = _state.update { s -> s.copy(options = s.options.filterIndexed { j, _ -> j != i }, scores = emptyList()) }

    fun decide() {
        val entry = host.selected.value ?: return
        val s = _state.value
        val options = s.options.filter { it.label.isNotBlank() }
        if (s.input.isBlank() || options.size < 2) {
            _state.update { it.copy(error = "Write the input and at least two options.") }
            return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                host.readiness.first { it is ModelHost.Readiness.Ready }
                val start = TimeSource.Monotonic.markNow()
                val missing = options.filter { key(entry.model, it) !in optionVectors }
                embedder.texts(entry, missing.map { EmbedPrompts.document(it.description.ifBlank { it.label }, it.label) })
                    .forEachIndexed { i, v -> optionVectors[key(entry.model, missing[i])] = v }
                val q = embedder.texts(entry, listOf(EmbedPrompts.classification(s.input))).first()
                val raw = options.map { cosine(q, optionVectors.getValue(key(entry.model, it))) }
                val p = DecisionMath.probabilities(raw)
                val expected = if (s.preset.kind == DecisionKind.Score) DecisionMath.expected(options.map { it.label }, p) else null
                val scores = options.mapIndexed { i, o -> Score(o, raw[i], p[i]) }.sortedByDescending { it.score }
                val ms = start.elapsedNow().inWholeMilliseconds
                println("IAG decision: ${scores.joinToString { "${it.option.label}=${(it.score * 1000).roundToInt() / 1000.0}" }} in $ms ms")
                _state.update { it.copy(scores = scores, expected = expected, ms = ms, busy = false) }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, error = ModelManager.describe(t)) }
            }
        }
    }

    private fun key(model: String, o: DecisionOption) = "$model|${o.label}|${o.description}"

    companion object {
        val PRESETS = listOf(
            DecisionPreset(
                "Support ticket", DecisionKind.Choice,
                listOf(
                    DecisionOption("Billing", "A question or problem about a payment, an invoice, a charge or a refund."),
                    DecisionOption("Technical problem", "Something does not work: an error, a crash, a bug, a feature that fails."),
                    DecisionOption("Account access", "Cannot log in, a forgotten password, a locked or hacked account."),
                    DecisionOption("Feedback", "An opinion, a suggestion or a compliment about the product."),
                ),
                "I was charged twice for my subscription this month.",
            ),
            DecisionPreset(
                "Needs a refund?", DecisionKind.Boolean,
                listOf(
                    DecisionOption("Yes", "The customer asks for their money back or to be refunded."),
                    DecisionOption("No", "The customer does not ask for money back."),
                ),
                "The headphones broke after two days, I want my money back.",
            ),
            DecisionPreset(
                "Review score", DecisionKind.Score,
                listOf(
                    DecisionOption("1", "Terrible: the worst, a complete waste, very angry."),
                    DecisionOption("2", "Poor: disappointing, several problems."),
                    DecisionOption("3", "Average: fine, nothing special, some good and some bad."),
                    DecisionOption("4", "Good: works well, happy with it, small issues."),
                    DecisionOption("5", "Excellent: perfect, love it, highly recommended."),
                ),
                "Works well and the battery lasts all day, though the case scratches easily.",
            ),
            DecisionPreset(
                "Sentiment", DecisionKind.Choice,
                listOf(
                    DecisionOption("Positive", "The writer is happy, pleased or enthusiastic."),
                    DecisionOption("Neutral", "The writer states facts without feelings either way."),
                    DecisionOption("Negative", "The writer is unhappy, angry or disappointed."),
                ),
                "The delivery was late and the box was damaged.",
            ),
            DecisionPreset(
                "Next step", DecisionKind.Choice,
                listOf(
                    DecisionOption("Reply now", "Urgent: needs an answer today."),
                    DecisionOption("Schedule", "Asks for a meeting, a call or a date."),
                    DecisionOption("Archive", "Information only, nothing to do."),
                ),
                "Could we find 30 minutes next week to go over the budget?",
            ),
        )
    }
}

@Composable
fun DecisionLabScreen(vm: DecisionLabViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    Scaffold(topBar = { GalleryTopBar("Decision Lab", onBack = onBack, below = { ModelSelectorChip(vm.host, compact = true) }) }) { p ->
        Box(Modifier.fillMaxSize().padding(p).centeredContent()) {
            ModelGate(vm.host, onOpenModels) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "A decision made with embeddings alone: the input is compared with each option, and no token is generated.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DecisionLabViewModel.PRESETS.forEach { pr ->
                            FilterChip(selected = s.preset == pr, onClick = { vm.usePreset(pr); vm.setInput(pr.example) }, label = { Text(pr.name) })
                        }
                    }
                    Text("Options", style = MaterialTheme.typography.labelLarge)
                    s.options.forEachIndexed { i, o ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(o.label, { vm.setOption(i, o.copy(label = it)) }, label = { Text("Option") }, singleLine = true, modifier = Modifier.weight(0.35f))
                            OutlinedTextField(o.description, { vm.setOption(i, o.copy(description = it)) }, label = { Text("What it means") }, modifier = Modifier.weight(0.65f))
                            IconButton(onClick = { vm.removeOption(i) }) { Icon(Icons.Outlined.Close, "Remove option") }
                        }
                    }
                    OutlinedButton(onClick = vm::addOption) { Text("Add an option") }
                    OutlinedTextField(s.input, vm::setInput, label = { Text("Input") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    Button(onClick = vm::decide, enabled = !s.busy) { Text(if (s.busy) "Deciding…" else "Decide") }
                    s.error?.let { Banner(it, kind = BannerKind.Warning) }
                    if (s.scores.isNotEmpty()) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val head = when (s.preset.kind) {
                                    DecisionKind.Score -> "Score: ${s.expected?.let { (it * 10).roundToInt() / 10.0 } ?: s.scores.first().option.label} of ${s.options.size}"
                                    else -> "Decision: ${s.scores.first().option.label}"
                                }
                                Text(head, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                s.scores.forEachIndexed { i, sc ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(sc.option.label, Modifier.width(140.dp), fontWeight = if (i == 0) FontWeight.SemiBold else null)
                                        val share = sc.probability.coerceIn(0.02f, 1f)
                                        Box(Modifier.weight(1f).height(14.dp)) {
                                            Box(
                                                Modifier.fillMaxWidth(share).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                                                    .background(if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                            )
                                        }
                                        Text("  ${(sc.probability * 100).roundToInt()} %  (${(sc.score * 1000).roundToInt() / 1000.0})", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                Text("${s.ms} ms · 0 tokens generated · shares are a softmax of the similarities (in brackets)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        }
    }
}
