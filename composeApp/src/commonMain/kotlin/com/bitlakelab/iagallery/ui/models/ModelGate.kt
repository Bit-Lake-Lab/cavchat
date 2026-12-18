package com.bitlakelab.iagallery.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.catalog.DeviceFit
import com.bitlakelab.iagallery.catalog.formatBytes
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.models.ModelStatus
import org.koin.compose.koinInject

fun downloadStarter(manager: ModelManager) = DownloadStarter(
    manager::needsLicense, manager::acceptLicense,
    { e -> manager.fit(e).takeIf { it is DeviceFit.Result.TooLittleRam }?.let { DeviceFit.describe(it) } },
    manager::download,
)

/** The model picker shown in a feature's top bar. */
@Composable
fun ModelSelectorChip(host: ModelHost, compact: Boolean = false) {
    val models by host.models.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val manager = koinInject<ModelManager>()
    val status by manager.status.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { open = true }, modifier = Modifier.widthIn(max = 260.dp).testTag("model-selector"),
            contentPadding = if (compact) androidx.compose.foundation.layout.PaddingValues(0.dp) else androidx.compose.material3.ButtonDefaults.TextButtonContentPadding,
        ) {
            Text(
                selected?.displayName ?: "No model", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = if (compact) MaterialTheme.typography.labelLarge else androidx.compose.material3.LocalTextStyle.current,
            )
            Icon(Icons.Outlined.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            models.forEach { m ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(m.displayName)
                            Text(
                                when (val s = status[m.id]) {
                                    is ModelStatus.Installed -> "Downloaded"
                                    is ModelStatus.Downloading -> phaseLabel(s.phase)
                                    else -> if (m.downloadable) "Not downloaded" else "Not in the repository yet"
                                },
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = {
                        Icon(
                            if (status[m.id] is ModelStatus.Installed) Icons.Outlined.CheckCircle else Icons.Outlined.CloudDownload,
                            null, Modifier.size(18.dp),
                        )
                    },
                    onClick = { host.select(m.id); open = false },
                )
            }
        }
    }
}

/**
 * Shows [content] once the feature's model is downloaded and loaded; until then, what is missing:
 * no model for the task, a download (with licence and memory checks), the load, or an error.
 */
@Composable
fun ModelGate(
    host: ModelHost,
    onOpenModels: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (CatalogEntry) -> Unit,
) {
    val manager = koinInject<ModelManager>()
    val readiness by host.readiness.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val status by manager.status.collectAsStateWithLifecycle()
    val download = rememberDownloadFlow(remember(manager) { downloadStarter(manager) })
    val entry = selected
    when (val r = readiness) {
        is ModelHost.Readiness.Ready -> if (entry != null) content(entry)
        ModelHost.Readiness.NoModel -> Centered(modifier) {
            Icon(Icons.Outlined.Inventory2, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text("No model for this feature in the catalog yet.", textAlign = TextAlign.Center)
            OutlinedButton(onClick = onOpenModels) { Text("Open the model manager") }
        }
        ModelHost.Readiness.NeedsDownload -> Centered(modifier) {
            if (entry == null) return@Centered
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), shape = CardShape) {
                Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(entry.displayName, style = MaterialTheme.typography.titleLarge)
                    if (entry.description.isNotBlank()) Text(entry.description, style = MaterialTheme.typography.bodySmall)
                    Text("Size: ${formatBytes(entry.bytes)}" + (entry.minRamGb?.let { " · needs $it GB RAM" } ?: ""), style = MaterialTheme.typography.labelMedium)
                    if (!entry.downloadable) {
                        Text("Not in the model repository yet (${entry.status}).", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    } else if (!entry.runnable) {
                        Text(
                            "Stored and served by CAVS DB, but the runtime does not run this model yet (${entry.status}).",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    (status[entry.id] as? ModelStatus.Failed)?.let {
                        Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { download(entry) }, enabled = entry.downloadable, modifier = Modifier.testTag("gate-download")) {
                        Text("Download and start")
                    }
                    TextButton(onClick = onOpenModels) { Text("Other models") }
                }
            }
        }
        is ModelHost.Readiness.Preparing -> Centered(modifier) {
            val s = status[entry?.id ?: ""]
            if (s is ModelStatus.Downloading) {
                DownloadProgress(s, Modifier.widthIn(max = 360.dp))
                TextButton(onClick = { entry?.let(manager::cancel) }) { Text("Cancel") }
            } else {
                CircularProgressIndicator()
                Text(
                    if (r.phase == "load") "Loading ${entry?.displayName ?: "the model"}…" else phaseLabel(r.phase) + "…",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (r.total > 0) LinearProgressIndicator(progress = { (r.done.toFloat() / r.total).coerceIn(0f, 1f) }, modifier = Modifier.widthIn(max = 300.dp))
            }
        }
        is ModelHost.Readiness.Failed -> Centered(modifier) {
            Text("Could not start ${entry?.displayName ?: "the model"}", style = MaterialTheme.typography.titleMedium)
            Text(r.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
            Button(onClick = host::prepare) { Text("Retry") }
            TextButton(onClick = onOpenModels) { Text("Open the model manager") }
        }
    }
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}
