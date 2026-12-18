package com.bitlakelab.iagallery.ui.promptlab

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.platform.rememberClipboard
import com.bitlakelab.iagallery.platform.rememberTextSharer
import com.bitlakelab.iagallery.ui.chat.ConfigDialog
import com.bitlakelab.iagallery.ui.chat.StatsCard
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.models.ModelGate
import com.bitlakelab.iagallery.ui.models.ModelSelectorChip
import com.bitlakelab.iagallery.feature.promptlab.PromptTemplates

@Composable
fun PromptLabScreen(vm: PromptLabViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    val selected by vm.host.selected.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    var showConfig by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            GalleryTopBar(
                "Prompt Lab", onBack = onBack,
                below = { ModelSelectorChip(vm.host, compact = true) },
                actions = {
                    Box {
                        IconButton(onClick = { showHistory = true }, enabled = history.isNotEmpty()) { Icon(Icons.Outlined.History, "Input history") }
                        DropdownMenu(expanded = showHistory, onDismissRequest = { showHistory = false }) {
                            history.forEach { h ->
                                DropdownMenuItem(
                                    text = { Text(h, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(max = 48.dp)) },
                                    onClick = { vm.setInput(h); showHistory = false },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Clear history") }, onClick = { vm.clearHistory(); showHistory = false })
                        }
                    }
                    IconButton(onClick = { showConfig = true }, enabled = selected != null) { Icon(Icons.Outlined.Tune, "Model settings") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).centeredContent()) {
            ModelGate(vm.host, onOpenModels) { _ -> PromptLabBody(vm) }
        }
    }
    val e = selected
    if (showConfig && e != null) ConfigDialog(e, vm.config(e), onDismiss = { showConfig = false }, onSave = { vm.setConfig(e, it) })
}

@Composable
private fun PromptLabBody(vm: PromptLabViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    com.bitlakelab.iagallery.ui.common.ShortcutHandler { k ->
        if (k == com.bitlakelab.iagallery.ui.common.Shortcut.Stop && s.running) { vm.stop(); true } else false
    }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        if (maxWidth > 840.dp) {
            // wide: the prompt on the left, the answer on the right
            Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { PromptPanel(vm, s) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { ResponsePanel(s) }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                PromptPanel(vm, s)
                Spacer(Modifier.size(16.dp))
                ResponsePanel(s)
            }
        }
    }
}

@Composable
private fun ColumnScope.PromptPanel(vm: PromptLabViewModel, s: PromptLabViewModel.State) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PromptTemplates.all.forEach { t ->
            FilterChip(selected = s.template.id == t.id, onClick = { vm.selectTemplate(t) }, label = { Text(t.label) })
        }
    }
    s.template.option?.let { opt ->
        Text(opt.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            opt.values.forEach { v -> FilterChip(selected = s.choice == v, onClick = { vm.choose(v) }, label = { Text(v) }) }
        }
    }
    com.bitlakelab.iagallery.ui.common.EnterSendTextField(
        value = s.input, onValueChange = vm::setInput, onSend = vm::run, canSend = !s.running && s.input.isNotBlank(),
        label = { Text(s.template.inputHint) },
        minLines = 4, maxLines = 12, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("prompt-input"),
    )
    Text("Examples", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        s.template.examples.forEach { ex ->
            SuggestionChip(onClick = { vm.setInput(ex) }, label = { Text(ex, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(max = 40.dp)) })
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
        if (s.running) {
            OutlinedButton(onClick = vm::stop, modifier = Modifier.testTag("stop")) { Icon(Icons.Outlined.Stop, null); Text("Stop") }
        } else {
            Button(onClick = vm::run, enabled = s.input.isNotBlank(), modifier = Modifier.testTag("run")) {
                Icon(Icons.AutoMirrored.Filled.Send, null); Spacer(Modifier.size(6.dp)); Text("Run")
            }
        }
    }
}

@Composable
private fun ResponsePanel(s: PromptLabViewModel.State) {
    val copy = rememberClipboard()
    val share = rememberTextSharer()
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Response", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (s.output.isNotEmpty() && !s.running) {
                    IconButton(onClick = { copy(s.output) }) { Icon(Icons.Outlined.ContentCopy, "Copy") }
                    IconButton(onClick = { share(s.output) }) { Icon(Icons.Outlined.Share, "Share") }
                }
            }
            when {
                s.sentPrompt == null -> Text(
                    "Pick a template, write or pick an input, and run it. Each run is a single turn: nothing of an earlier run is kept.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                s.output.isEmpty() && s.running -> Text("…", style = MaterialTheme.typography.titleLarge)
                else -> androidx.compose.foundation.text.selection.SelectionContainer {
                    com.bitlakelab.iagallery.ui.markdown.MarkdownView(s.output, Modifier.fillMaxWidth().testTag("response"), streaming = s.running)
                }
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (s.finishReason == "cancelled") Text("Stopped", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            if (s.finishReason == "length") Text("Reached the token limit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            s.stats?.let { Spacer(Modifier.size(8.dp)); StatsCard(it) }
        }
    }
}
