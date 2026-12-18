package com.bitlakelab.iagallery.ui.models

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.catalog.DeviceFit
import com.bitlakelab.iagallery.catalog.formatBytes
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.models.ModelStatus
import com.bitlakelab.iagallery.tasks.Tasks
import com.bitlakelab.iagallery.ui.common.EmptyState
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.common.SectionHeader
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ModelInfoViewModel(
    private val modelId: String,
    private val manager: ModelManager,
    private val catalog: CatalogRepository,
) : ViewModel() {
    val entry: StateFlow<Pair<CatalogEntry, ModelStatus>?> = combine(catalog.catalog, manager.status) { c, s ->
        c.models.firstOrNull { it.id == modelId }?.let { it to (s[it.id] ?: ModelStatus.NotInstalled) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val starter = DownloadStarter(
        manager::needsLicense, manager::acceptLicense,
        { e -> manager.fit(e).takeIf { it is DeviceFit.Result.TooLittleRam }?.let { DeviceFit.describe(it) } },
        manager::download,
    )

    fun bytes(e: CatalogEntry) = catalog.servedBytes(e)
    fun fit(e: CatalogEntry) = DeviceFit.describe(manager.fit(e))
    fun cancel(e: CatalogEntry) = manager.cancel(e)
    fun delete(e: CatalogEntry) { viewModelScope.launch { manager.delete(e) } }
    fun unload(e: CatalogEntry) { viewModelScope.launch { manager.unload(e) } }
}

@Composable
fun ModelInfoScreen(vm: ModelInfoViewModel, onBack: () -> Unit, onTry: (String, String) -> Unit) {
    val pair by vm.entry.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    val download = rememberDownloadFlow(vm.starter)
    Scaffold(topBar = { GalleryTopBar(pair?.first?.displayName ?: "Model", subtitle = "Model info", onBack = onBack) }) { padding ->
        val (e, status) = pair ?: run {
            EmptyState(androidx.compose.material.icons.Icons.Outlined.Info, "Unknown model", "This model is not in the catalog.", Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).centeredContent().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(e.displayName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodyMedium)
            StatusChip(status, e, null)
            when (status) {
                is ModelStatus.Downloading -> { DownloadProgress(status); TextButton(onClick = { vm.cancel(e) }) { Text("Cancel") } }
                is ModelStatus.Installed -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onTry(e.tasks.first(), e.id) }) { Text("Try it") }
                    if (status.loaded) OutlinedButton(onClick = { vm.unload(e) }) { Text("Unload") }
                    OutlinedButton(onClick = { vm.delete(e) }) { Text("Delete") }
                }
                else -> Button(onClick = { download(e) }, enabled = e.downloadable) { Text("Download") }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Details")
            Field("Model", e.model)
            Field("Size", formatBytes((status as? ModelStatus.Installed)?.bytesOnDisk?.takeIf { it > 0 } ?: vm.bytes(e)))
            (status as? ModelStatus.Installed)?.manifestId?.let { Field("Manifest", it) }
            e.minRamGb?.let { Field("Memory", "${it} GB RAM or more" + (vm.fit(e)?.let { p -> " — $p" } ?: "")) }
            e.status?.let { Field("Repository status", it) }
            e.defaults.let { d ->
                Field(
                    "Defaults",
                    listOfNotNull(
                        d.temperature?.let { "temperature $it" }, d.topK?.let { "top-k $it" }, d.topP?.let { "top-p $it" },
                        d.maxTokens?.let { "max tokens $it" }, d.maxContext?.let { "context $it" },
                        d.devices.takeIf { it.isNotEmpty() }?.joinToString("/"),
                    ).joinToString(" · ").ifEmpty { "—" },
                )
            }
            SectionHeader("Tasks")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                e.tasks.forEach { t -> AssistChip(onClick = { if (status is ModelStatus.Installed) onTry(t, e.id) }, label = { Text(Tasks.byId(t)?.label ?: t) }) }
            }
            SectionHeader("Capabilities")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                e.capabilities.forEach { c -> AssistChip(onClick = {}, label = { Text(c) }) }
            }
            SectionHeader("Origin and licence")
            e.origin?.repo?.let { repo -> TextButton(onClick = { uri.openUri("https://huggingface.co/$repo") }) { Text("huggingface.co/$repo" + (e.origin.revision?.let { " @ ${it.take(10)}" } ?: "")) } }
            e.license?.let { l ->
                Field("Licence", l.id + if (l.mustAccept) " (must be accepted)" else "")
                l.url?.let { TextButton(onClick = { uri.openUri(it) }) { Text("Read the licence") } }
            }
            Text(
                "Stored and delivered by CAVS DB: content-addressed, verified on download, shared chunks downloaded once.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
