package com.bitlakelab.cavchat.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.catalog.Capability
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.settings.Accelerator
import com.bitlakelab.cavchat.settings.ModelConfig
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlin.math.roundToInt

/** Gallery's "Configurations" dialog: model configs and the system prompt. */
@Composable
fun ConfigDialog(
    entry: CatalogEntry,
    initial: ModelConfig,
    onDismiss: () -> Unit,
    onSave: (ModelConfig) -> Unit,
    showSystemPrompt: Boolean = true,
    /** The device choice; not where the runtime picks it (the one the computer's apps share). */
    showAccelerator: Boolean = true,
) {
    var c by remember { mutableStateOf(initial) }
    var tab by remember { mutableIntStateOf(0) }
    val maxTokensCap = (entry.defaults.maxContext ?: 4096).coerceIn(256, 8192)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configurations") },
        text = {
            Column {
                if (showSystemPrompt) {
                    PrimaryTabRow(selectedTabIndex = tab) {
                        Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Model configs") })
                        Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("System prompt") })
                    }
                }
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tab == 0) {
                        LabeledSlider("Max tokens", c.maxTokens.toFloat(), 16f..maxTokensCap.toFloat(), c.maxTokens.toString()) {
                            c = c.copy(maxTokens = it.roundToInt())
                        }
                        LabeledSlider("TopK", c.topK.toFloat(), 1f..100f, c.topK.toString()) { c = c.copy(topK = it.roundToInt()) }
                        LabeledSlider("TopP", c.topP, 0f..1f, oneDecimal(c.topP.toDouble(), 2)) { c = c.copy(topP = it) }
                        LabeledSlider("Temperature", c.temperature, 0f..2f, oneDecimal(c.temperature.toDouble(), 2)) { c = c.copy(temperature = it) }
                        if (showAccelerator) {
                            Text("Accelerator", style = MaterialTheme.typography.labelLarge)
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                Accelerator.entries.forEachIndexed { i, a ->
                                    SegmentedButton(
                                        selected = c.accelerator == a, onClick = { c = c.copy(accelerator = a) },
                                        shape = SegmentedButtonDefaults.itemShape(i, Accelerator.entries.size),
                                    ) { Text(ChatViewModel.acceleratorLabel(a)) }
                                }
                            }
                        }
                        if (entry.has(Capability.THINKING)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Enable thinking", Modifier.weight(1f))
                                Switch(c.thinking, { c = c.copy(thinking = it) })
                            }
                        }
                        TextButton(onClick = { c = SettingsRepository.defaultConfig(entry).copy(systemPrompt = c.systemPrompt) }) { Text("Reset to defaults") }
                    } else {
                        OutlinedTextField(
                            value = c.systemPrompt, onValueChange = { c = c.copy(systemPrompt = it) },
                            label = { Text("System prompt") }, minLines = 5, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(c); onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onChange: (Float) -> Unit) {
    Column {
        Row {
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(shown, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range)
    }
}
