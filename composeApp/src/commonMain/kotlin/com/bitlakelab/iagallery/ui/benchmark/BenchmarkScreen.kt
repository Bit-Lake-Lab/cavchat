package com.bitlakelab.iagallery.ui.benchmark

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkPrompts
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkResult
import com.bitlakelab.iagallery.feature.benchmark.LengthResult
import com.bitlakelab.iagallery.feature.benchmark.Stat
import com.bitlakelab.iagallery.models.ModelStatus
import com.bitlakelab.iagallery.ui.chat.oneDecimal
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.common.SectionHeader

@Composable
fun BenchmarkScreen(vm: BenchmarkViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    Scaffold(topBar = { GalleryTopBar("Benchmark", subtitle = "Prefill and decode speed, time to first token, load time", onBack = onBack) }) { p ->
        LazyColumn(
            Modifier.padding(p).centeredContent(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth().widthIn(max = 900.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ModelMenu(state, models.map { it.id to it.displayName }, { status[it] is ModelStatus.Installed }, enabled = !state.running) { id ->
                            vm.update { it.copy(modelId = id) }
                        }
                        Text("Accelerator", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("auto" to "Auto", "cpu" to "CPU", "gpu" to "GPU").forEach { (k, label) ->
                                FilterChip(
                                    selected = state.backend == k, enabled = !state.running,
                                    onClick = { vm.update { it.copy(backend = k) } }, label = { Text(label) },
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField("Prefill tokens", state.prefill, !state.running, 200, KeyboardType.Text) { v -> vm.update { it.copy(prefill = v) } }
                            NumberField("Decode tokens", state.decode, !state.running, 140) { v -> vm.update { it.copy(decode = v) } }
                            NumberField("Runs", state.runs, !state.running, 80) { v -> vm.update { it.copy(runs = v) } }
                            NumberField("Warm-up", state.warmup, !state.running, 90) { v -> vm.update { it.copy(warmup = v) } }
                        }
                        Text(
                            "${BenchmarkPrompts.EXACT.joinToString(", ")} tokens are the shared benchmark prompts; other lengths are approximate " +
                                "and the result says how many tokens were read. Several lengths: separate them with commas.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(state.reload, onCheckedChange = { v -> vm.update { it.copy(reload = v) } }, enabled = !state.running)
                            Spacer(Modifier.width(8.dp))
                            Text("Load the model before every run (times the load each time)", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (state.running) {
                            OutlinedButton(onClick = vm::stop) { Text("Stop") }
                        } else {
                            Button(onClick = vm::start, enabled = state.modelId != null) { Text("Benchmark") }
                        }
                    }
                }
            }
            if (state.running) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                        Text(state.step, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            state.message?.let { m -> item { Banner(m, kind = BannerKind.Warning) } }
            state.shown?.let { r -> item { ResultCard(r, vm.pathOf(r)) } }
            if (state.history.isNotEmpty()) {
                item { SectionHeader("Results") }
                items(state.history, key = { it.id }) { r ->
                    ListItem(
                        headlineContent = { Text("${r.model.name} · ${r.settings.backend.uppercase()} · ${r.status}") },
                        supportingContent = { Text(headline(r)) },
                        trailingContent = {
                            IconButton(onClick = { vm.delete(r) }, enabled = !state.running) { Icon(Icons.Outlined.Delete, "Delete result") }
                        },
                        modifier = Modifier.clickable { vm.open(r) },
                    )
                }
            }
        }
    }
}

private fun headline(r: BenchmarkResult): String {
    val first = r.results.firstOrNull { it.summary.isNotEmpty() }
    val when_ = r.startedAt.replace('T', ' ').substringBefore('.').removeSuffix("Z")
    if (first == null) return "$when_ UTC"
    val pre = first.summary["prefill_tps"]?.median?.let { oneDecimal(it) } ?: "-"
    val dec = first.summary["decode_tps"]?.median?.let { oneDecimal(it) } ?: "-"
    return "$when_ UTC · prefill ${first.prefillTokens}: $pre tok/s · decode $dec tok/s"
}

@Composable
private fun ModelMenu(
    state: BenchmarkViewModel.State,
    models: List<Pair<String, String>>,
    installed: (String) -> Boolean,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled) {
            val name = models.firstOrNull { it.first == state.modelId }?.second ?: state.modelId ?: "Choose a model"
            Text(name + if (state.modelId != null && !installed(state.modelId)) " (not downloaded)" else "")
            Icon(Icons.Outlined.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            models.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name + if (installed(id)) "" else " (not downloaded)") },
                    onClick = { open = false; onPick(id) },
                )
            }
        }
    }
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    enabled: Boolean,
    width: Int,
    keyboard: KeyboardType = KeyboardType.Number,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.width(width.dp),
    )
}

@Composable
private fun ResultCard(r: BenchmarkResult, path: String) {
    Card(
        Modifier.fillMaxWidth().widthIn(max = 900.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(r.model.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val device = r.prepare?.let { "${it.engine} · ${it.device}" } ?: r.settings.backend
            Text(
                "${r.settings.backend.uppercase()} ($device) · decode ${r.settings.decode} tokens · ${r.settings.runs} runs" +
                    (if (r.settings.warmup > 0) " after ${r.settings.warmup} warm-up" else "") +
                    (if (r.settings.reload) " · load before each run" else "") + " · ${r.status}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            r.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            r.prepare?.let { pr ->
                Text(
                    "First load ${oneDecimal(pr.wallMs / 1000.0, 2)} s (the runtime's load ${oneDecimal(pr.loadMs / 1000.0, 2)} s" +
                        (if (pr.bytesFetched > 0) ", downloaded ${com.bitlakelab.iagallery.catalog.formatBytes(pr.bytesFetched)}" else "") + ")",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            r.results.forEach { l -> LengthTable(l) }
            SelectionContainer {
                Text("Saved to $path", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LengthTable(l: LengthResult) {
    val measured = l.runs.filter { !it.warmup }
    val read = measured.firstOrNull()?.promptTokens
    HorizontalDivider()
    Text(
        "Prefill ${l.prefillTokens} tokens" + (read?.let { " · $it read with the chat template" } ?: "") +
            " · ${measured.size} runs" + if (l.exactPrompt) "" else " · approximate prompt",
        style = MaterialTheme.typography.titleSmall,
    )
    if (l.summary.isEmpty()) return
    val rows = listOf(
        Triple("Prefill speed (tok/s)", l.summary["prefill_tps"], 1.0),
        Triple("Decode speed (tok/s)", l.summary["decode_tps"], 1.0),
        Triple("Time to first token (s)", l.summary["ttft_ms"], 0.001),
        Triple("Load time (s)", l.summary["load_ms"], 0.001),
    ).filter { it.second != null }
    Row(Modifier.fillMaxWidth()) {
        Cell("", 2f, header = true)
        listOf("Median", "Avg", "Min", "Max").forEach { Cell(it, 1f, header = true) }
    }
    rows.forEach { (label, stat, scale) ->
        Row(Modifier.fillMaxWidth()) {
            Cell(label, 2f)
            values(stat!!, scale).forEach { Cell(it, 1f) }
        }
    }
}

private fun values(s: Stat, scale: Double) = listOf(s.median, s.avg, s.min, s.max).map { oneDecimal(it * scale, if (scale < 1) 2 else 1) }

@Composable
private fun androidx.compose.foundation.layout.RowScope.Cell(text: String, weight: Float, header: Boolean = false) {
    Text(
        text, Modifier.weight(weight).padding(vertical = 2.dp),
        style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
        fontWeight = if (header) FontWeight.SemiBold else null,
    )
}
