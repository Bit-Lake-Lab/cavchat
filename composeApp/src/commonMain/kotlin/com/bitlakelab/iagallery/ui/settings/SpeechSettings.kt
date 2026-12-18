package com.bitlakelab.iagallery.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.formatBytes
import com.bitlakelab.iagallery.feature.voice.VoiceService
import com.bitlakelab.iagallery.models.ModelStatus
import com.bitlakelab.iagallery.settings.AppSettings
import com.bitlakelab.iagallery.ui.chat.oneDecimal

/** Settings › Speech: the dictation and read-aloud engines, the voice and its speed. */
@Composable
fun SpeechSettings(vm: SettingsViewModel, s: AppSettings) {
    val status by vm.modelStatus.collectAsStateWithLifecycle()
    val voices by vm.voice.voices.collectAsStateWithLifecycle()
    val asr = vm.voice.asrModels()
    val tts = vm.voice.ttsModels()

    Text("Dictation", style = MaterialTheme.typography.labelLarge)
    EngineChips(
        listOf(VoiceService.SYSTEM to vm.systemDictationLabel) + asr.map { it.id to it.displayName },
        s.asrEngine,
    ) { id -> vm.update { it.copy(asrEngine = id) } }
    asr.firstOrNull { it.id == s.asrEngine }?.let { ModelState(vm, it, status[it.id]) }
    Pending(vm.voice.pendingModels("asr"))

    Text("Read aloud", style = MaterialTheme.typography.labelLarge)
    EngineChips(
        listOf(VoiceService.SYSTEM to (if (vm.voice.systemTtsAvailable) "System voice" else "System voice (none here)")) +
            tts.map { it.id to it.displayName },
        s.ttsEngine,
    ) { id -> vm.update { it.copy(ttsEngine = id, ttsVoice = "") } }
    Pending(vm.voice.pendingModels("tts"))
    val ttsModel = tts.firstOrNull { it.id == s.ttsEngine }
    if (ttsModel != null) {
        ModelState(vm, ttsModel, status[ttsModel.id])
        if (VoiceService.englishOnly(ttsModel)) {
            Text("${ttsModel.displayName} reads English text.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        var voice by remember(s.ttsVoice) { mutableStateOf(s.ttsVoice) }
        OutlinedTextField(
            value = voice, onValueChange = { voice = it; vm.update { st -> st.copy(ttsVoice = it.trim()) } },
            label = { Text("Voice") }, placeholder = { Text("the model's default") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (voices.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VoiceService.usableVoices(ttsModel, voices).take(24).forEach { v ->
                    FilterChip(selected = v == s.ttsVoice, onClick = { vm.update { it.copy(ttsVoice = v) } }, label = { Text(v) })
                }
            }
        }
    }
    if (VoiceService.takesSpeed(ttsModel)) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Speed ${oneDecimal(s.ttsSpeed.toDouble())}×", modifier = Modifier.weight(0.3f))
        Slider(
            value = s.ttsSpeed, onValueChange = { v -> vm.update { it.copy(ttsSpeed = (v * 10).toInt() / 10f) } },
            valueRange = 0.5f..2f, modifier = Modifier.weight(0.7f),
        )
    }
    OutlinedButton(onClick = { vm.voice.read(SAMPLE) }) { Text("Try the voice") }
}

private const val SAMPLE = "Hello! This is how answers will sound when they are read aloud."

/** Models the catalog lists with a status other than ready: shown, not offered. */
@Composable
private fun Pending(models: List<CatalogEntry>) {
    if (models.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        models.forEach { e -> FilterChip(selected = false, enabled = false, onClick = {}, label = { Text("${e.displayName} (${e.status ?: "not ready"})") }) }
    }
}

@Composable
private fun EngineChips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (id, label) -> FilterChip(selected = id == selected, onClick = { onSelect(id) }, label = { Text(label) }) }
    }
}

@Composable
private fun ModelState(vm: SettingsViewModel, e: CatalogEntry, s: ModelStatus?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (s) {
            is ModelStatus.Installed -> Text("${e.displayName}: downloaded, ${formatBytes(s.bytesOnDisk)}", style = MaterialTheme.typography.bodySmall)
            is ModelStatus.Downloading -> {
                Text("${e.displayName}: ${s.phase}…", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { if (s.total > 0) s.done.toFloat() / s.total else 0f }, modifier = Modifier.fillMaxWidth())
            }
            is ModelStatus.Failed -> Text("${e.displayName}: ${s.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${e.displayName} is not downloaded (${formatBytes(e.bytes)})", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { vm.download(e) }) { Text(if (vm.needsLicense(e)) "Accept licence and download" else "Download") }
            }
        }
    }
}
