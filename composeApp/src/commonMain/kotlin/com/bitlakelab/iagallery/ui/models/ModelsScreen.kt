package com.bitlakelab.iagallery.ui.models

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.iagallery.catalog.Capability
import com.bitlakelab.iagallery.catalog.formatBytes
import com.bitlakelab.iagallery.models.ModelStatus
import com.bitlakelab.iagallery.platform.PickKind
import com.bitlakelab.iagallery.platform.rememberFilePicker
import com.bitlakelab.iagallery.tasks.Tasks
import com.bitlakelab.iagallery.ui.common.EmptyState
import com.bitlakelab.iagallery.ui.common.GalleryTopBar

@Composable
fun ModelsScreen(
    vm: ModelsViewModel,
    onBack: () -> Unit,
    onInfo: (String) -> Unit,
    onTry: (taskId: String, modelId: String) -> Unit,
) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val task by vm.task.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val unlisted by vm.unlisted.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var importOpen by remember { mutableStateOf(false) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.consumeMessage() } }
    val startDownload = rememberDownloadFlow(
        DownloadStarter(vm::needsLicense, vm::acceptLicense, { e -> rows.firstOrNull { it.entry.id == e.id }?.fitProblem }, vm::download),
    )
    Scaffold(
        topBar = {
            GalleryTopBar(
                "Models", subtitle = task?.let { Tasks.byId(it)?.label } ?: "All tasks", onBack = onBack,
                actions = {
                    IconButton(onClick = { importOpen = true }) { Icon(Icons.Outlined.Add, "Import a model") }
                    IconButton(onClick = vm::refresh) { Icon(Icons.Outlined.Refresh, "Refresh catalog") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).centeredContent()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = task == null, onClick = { vm.setTask(null) }, label = { Text("All") })
                (Tasks.all + Tasks.speech).filter { t -> t.modelTasks.size == 1 }.forEach { t ->
                    FilterChip(selected = task == t.id, onClick = { vm.setTask(t.id) }, label = { Text(t.label) })
                }
            }
            if (rows.isEmpty()) {
                EmptyState(Icons.Outlined.Inventory2, "No models", "The catalog lists no model for this task yet.")
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.testTag("model-list"),
                ) {
                    items(rows, key = { it.entry.id }) { row ->
                        ModelCard(
                            row,
                            onDownload = { startDownload(row.entry) },
                            onCancel = { vm.cancel(row.entry) },
                            onDelete = { vm.delete(row.entry) },
                            onInfo = { onInfo(row.entry.id) },
                            onTry = { onTry(task?.takeIf { row.entry.supports(it) } ?: row.entry.tasks.first(), row.entry.id) },
                        )
                    }
                }
            }
        }
    }
    if (importOpen) ImportDialog(vm, unlisted) { importOpen = false }
}

@Composable
private fun ModelCard(
    row: ModelRow,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onInfo: () -> Unit,
    onTry: () -> Unit,
) {
    val e = row.entry
    Card(
        shape = CardShape, modifier = Modifier.fillMaxWidth().clickable(onClick = onInfo).testTag("model-${e.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(e.model, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onInfo) { Icon(Icons.Outlined.Info, "Model info") }
            }
            if (e.description.isNotBlank()) {
                Text(e.description, style = MaterialTheme.typography.bodySmall, maxLines = 3, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val size = (row.status as? ModelStatus.Installed)?.bytesOnDisk?.takeIf { it > 0 } ?: row.bytes
                InfoLine(Icons.Outlined.Storage, formatBytes(size))
                e.minRamGb?.let { InfoLine(Icons.Outlined.Memory, "${it.toInt()} GB RAM", if (row.fitProblem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            row.fitProblem?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            StatusChip(row.status, e, row.served)
            when (val s = row.status) {
                is ModelStatus.Downloading -> {
                    DownloadProgress(s)
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
                is ModelStatus.Installed -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onTry, modifier = Modifier.testTag("try-${e.id}")) { Text("Try it") }
                    OutlinedButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, null); Spacer(Modifier.width(6.dp)); Text("Delete") }
                }
                is ModelStatus.Failed -> {
                    Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onDownload, enabled = e.downloadable) { Text("Retry") }
                }
                ModelStatus.NotInstalled -> Button(onClick = onDownload, enabled = e.downloadable, modifier = Modifier.testTag("download-${e.id}")) {
                    Text("Download")
                }
            }
        }
    }
}

@Composable
private fun ImportDialog(vm: ModelsViewModel, unlisted: List<RemoteModel>, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf<RemoteModel?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val pickJson = rememberFilePicker(PickKind.Json) { f ->
        vm.importCatalogJson(f.bytes.decodeToString()).fold({ onDismiss() }, { error = "Not a catalog entry: ${it.message}" })
    }
    val target = picked
    if (target == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Import a model") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Add a model the source serves but the catalog does not list, or a catalog entry from a JSON file.", style = MaterialTheme.typography.bodySmall)
                    if (unlisted.isEmpty()) {
                        Text("The source serves no unlisted model (or the runtime cannot reach it).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    unlisted.forEach { m ->
                        TextButton(onClick = { picked = m }) { Text("${m.name}@${m.version} · ${m.format} · ${formatBytes(m.bytes)}") }
                    }
                    OutlinedButton(onClick = pickJson) { Text("From a catalog JSON file…") }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    } else {
        var name by remember { mutableStateOf(target.name) }
        val taskChoices = (Tasks.all + Tasks.speech).filter { it.modelTasks.size == 1 }
        var tasks by remember { mutableStateOf(setOf("llm_chat", "llm_prompt_lab")) }
        val capChoices = listOf(Capability.TEXT, Capability.IMAGE, Capability.AUDIO, Capability.TOOLS, Capability.THINKING, Capability.EMBED, Capability.TRANSCRIBE, Capability.SPEAK, Capability.SEGMENT)
        var caps by remember { mutableStateOf(setOf(Capability.TEXT)) }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Import ${target.name}") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) }
                    item { Text("Tasks", style = MaterialTheme.typography.titleSmall) }
                    items(taskChoices) { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(t.id in tasks, { on -> tasks = if (on) tasks + t.id else tasks - t.id }); Text(t.label)
                        }
                    }
                    item { Text("Capabilities", style = MaterialTheme.typography.titleSmall) }
                    items(capChoices) { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(c in caps, { on -> caps = if (on) caps + c else caps - c }); Text(c)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = tasks.isNotEmpty(), onClick = { vm.importServed(target, name, tasks.toList(), caps.toList()); onDismiss() }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { picked = null }) { Text("Back") } },
        )
    }
}
