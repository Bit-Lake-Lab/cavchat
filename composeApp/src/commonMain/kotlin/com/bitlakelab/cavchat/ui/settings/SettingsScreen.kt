package com.bitlakelab.cavchat.ui.settings

import com.bitlakelab.cavchat.ui.common.centeredContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.AppInfo
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.settings.EngineMode
import com.bitlakelab.cavchat.settings.ThemeMode
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.SectionHeader

@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val engine by vm.engine.collectAsStateWithLifecycle()
    val refresh by vm.refresh.collectAsStateWithLifecycle()
    Scaffold(topBar = { GalleryTopBar("Settings", onBack = onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).centeredContent().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AccountSection()

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Model source")
            var source by remember(s.sourceUrl) { mutableStateOf(s.sourceUrl) }
            OutlinedTextField(
                value = source, onValueChange = { source = it },
                label = { Text("CAVS DB server") }, placeholder = { Text(vm.defaultSource) },
                singleLine = true, modifier = Modifier.fillMaxWidth().testTag("source-url"),
                supportingText = { Text("Empty: ${vm.defaultSource}") },
            )
            var token by remember(s.sourceToken) { mutableStateOf(s.sourceToken) }
            OutlinedTextField(
                value = token, onValueChange = { token = it },
                label = { Text("Token (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
            var catalogUrl by remember(s.catalogUrl) { mutableStateOf(s.catalogUrl) }
            OutlinedTextField(
                value = catalogUrl, onValueChange = { catalogUrl = it },
                label = { Text("Catalog URL") }, placeholder = { Text("<source>/v1/objects/data?ns=files&key=catalog.json") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("In effect: ${vm.effectiveCatalogUrl}") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.update { it.copy(sourceUrl = source.trim(), catalogUrl = catalogUrl.trim(), sourceToken = token.trim()) } },
                    enabled = source.trim() != s.sourceUrl || catalogUrl.trim() != s.catalogUrl || token.trim() != s.sourceToken,
                ) { Text("Save") }
                OutlinedButton(onClick = vm::refreshCatalog, modifier = Modifier.testTag("refresh-catalog")) { Text("Refresh catalog") }
                OutlinedButton(onClick = vm::resetCatalog) { Text("Use bundled") }
            }
            Text(
                when (val r = refresh) {
                    CatalogRepository.RefreshState.Idle -> "The catalog bundled with the app, or the last one refreshed."
                    CatalogRepository.RefreshState.Running -> "Refreshing…"
                    is CatalogRepository.RefreshState.Done -> "Refreshed: ${r.models} models from ${r.from}"
                    is CatalogRepository.RefreshState.Failed -> "Refresh failed: ${r.message}"
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Engine")
            Choice(
                options = listOf(EngineMode.Auto to "CAVS Mesh", EngineMode.Demo to "Demo"),
                selected = s.engineMode, onSelect = { m -> vm.update { it.copy(engineMode = m) } },
            )
            Text(
                if (engine.isDemo) "In use: demo engine" + (engine.fallbackReason?.let { " — $it" } ?: "")
                else "In use: CAVS Mesh ${engine.runtimeVersion}, source ${engine.source}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            var threads by remember(s.threads) { mutableStateOf(if (s.threads == 0) "" else s.threads.toString()) }
            OutlinedTextField(
                value = threads,
                onValueChange = { v -> threads = v.filter { it.isDigit() }.take(2); vm.update { it.copy(threads = threads.toIntOrNull() ?: 0) } },
                label = { Text("CPU threads") }, placeholder = { Text("auto") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Speech")
            SpeechSettings(vm, s)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Read answers aloud", modifier = Modifier.weight(1f))
                Switch(checked = s.readAloud, onCheckedChange = { v -> vm.update { it.copy(readAloud = v) } })
            }
            var lang by remember(s.language) { mutableStateOf(s.language) }
            OutlinedTextField(
                value = lang, onValueChange = { lang = it; vm.update { st -> st.copy(language = it.trim()) } },
                label = { Text("Speech language (BCP 47)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Appearance")
            Choice(
                options = listOf(ThemeMode.System to "System", ThemeMode.Light to "Light", ThemeMode.Dark to "Dark"),
                selected = s.theme, onSelect = { m -> vm.update { it.copy(theme = m) } },
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("About")
            Text("${AppInfo.NAME} ${AppInfo.VERSION}", style = MaterialTheme.typography.bodyMedium)
            Text("${vm.platform.description} · RAM ${formatBytes(vm.platform.totalRamBytes)}", style = MaterialTheme.typography.bodySmall)
            Text("Data: ${vm.platform.dataDir}", style = MaterialTheme.typography.bodySmall)
            Text(
                "Features and assets ported from Google AI Edge Gallery (Apache License 2.0). Models carry their own licences.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (value, label) ->
            SegmentedButton(
                selected = value == selected, onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label) }
        }
    }
}
