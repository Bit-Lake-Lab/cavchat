package com.bitlakelab.cavchat.ui.models

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import com.bitlakelab.cavchat.catalog.Capability
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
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
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.DeviceFit
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.engine.EngineManager
import org.koin.compose.koinInject

fun downloadStarter(manager: ModelManager) = DownloadStarter(
    manager::needsLicense, manager::acceptLicense,
    { e -> manager.fit(e).takeIf { it is DeviceFit.Result.TooLittleRam }?.let { DeviceFit.describe(it) } },
    manager::download,
)

/**
 * Shows [content] once the feature's model is downloaded and loaded; until then, what is missing
 * ([ModelGateStatus]).
 */
@Composable
fun ModelGate(
    host: ModelHost,
    onOpenModels: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable (CatalogEntry) -> Unit,
) {
    val readiness by host.readiness.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val entry = selected
    if (readiness is ModelHost.Readiness.Ready) {
        if (entry != null) content(entry)
    } else {
        ModelGateStatus(host, onOpenModels, modifier)
    }
}

/**
 * What stands between the feature and its model: no model for the task, a download (with licence
 * and memory checks), the load, or an error. Empty once the model is ready.
 */
@Composable
fun ModelGateStatus(host: ModelHost, onOpenModels: (() -> Unit)?, modifier: Modifier = Modifier) {
    val manager = koinInject<ModelManager>()
    val readiness by host.readiness.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val status by manager.status.collectAsStateWithLifecycle()
    val download = rememberDownloadFlow(remember(manager) { downloadStarter(manager) })
    val engines = koinInject<EngineManager>()
    val engine by engines.state.collectAsStateWithLifecycle()
    val runtime by manager.runtime.collectAsStateWithLifecycle()
    val entry = selected
    val failure = engine.failure
    if (failure != null && readiness !is ModelHost.Readiness.Ready) {
        RuntimeUnavailable(failure, onRetry = engines::reopen, modifier)
        return
    }
    when (val r = readiness) {
        is ModelHost.Readiness.Ready -> {}
        ModelHost.Readiness.Idle -> Centered(modifier) {
            Button(onClick = host::load) { Text("Load ${entry?.displayName ?: "the model"}") }
        }
        ModelHost.Readiness.NoModel -> Centered(modifier) {
            Icon(Icons.Outlined.Inventory2, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text("No chat model in the catalog yet.", textAlign = TextAlign.Center)
            if (onOpenModels != null) OutlinedButton(onClick = onOpenModels) { Text("Choose a model") }
        }
        ModelHost.Readiness.NeedsDownload -> Centered(modifier) {
            if (entry == null) return@Centered
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow, shape = CardShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.widthIn(max = 460.dp),
            ) {
                Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.CloudDownload, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(entry.displayName, style = MaterialTheme.typography.titleLarge)
                    if (entry.description.isNotBlank()) Text(entry.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Size: ${formatBytes(entry.bytes)}" + (entry.minRamGb?.let { " · needs $it GB RAM" } ?: "") +
                            (entry.sourceName?.let { " · from $it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    val tooOld = entry.needsNewerRuntime(runtime.importer)
                    if (!entry.downloadable) {
                        Text("Not in the model repository yet (${entry.status}).", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    } else if (tooOld) {
                        Text(
                            "This model needs a newer version of CavChat. Update CavChat to install it.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("gate-needs-update"),
                        )
                    } else if (!entry.runnable) {
                        Text(
                            "Stored and served by CAVS DB, but the runtime does not run this model yet (${entry.status}).",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    (status[entry.id] as? ModelStatus.Failed)?.takeIf { !tooOld }?.let {
                        Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { download(entry) }, enabled = entry.downloadable && !tooOld, modifier = Modifier.testTag("gate-download")) {
                            Text("Download and start")
                        }
                        if (onOpenModels != null) TextButton(onClick = onOpenModels) { Text("Other models") }
                    }
                }
            }
        }
        ModelHost.Readiness.NeedsReconvert -> Centered(modifier) {
            if (entry == null) return@Centered
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow, shape = CardShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.widthIn(max = 460.dp),
            ) {
                Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.CloudDownload, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(entry.displayName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "This version of CavChat stores models in a newer way. ${entry.displayName} has to be converted again before it starts, which downloads its files again.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("gate-reconvert-why"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { manager.reconvert(entry) }, modifier = Modifier.testTag("gate-reconvert")) {
                            Text(reconvertAction(manager.reconvertBytes(entry)))
                        }
                        if (onOpenModels != null) TextButton(onClick = onOpenModels) { Text("Other models") }
                    }
                }
            }
        }
        is ModelHost.Readiness.Preparing -> Centered(modifier) {
            val s = status[entry?.id ?: ""]
            if (s is ModelStatus.Downloading) {
                DownloadProgress(s, Modifier.widthIn(max = 360.dp), entry = entry)
            } else {
                CircularProgressIndicator()
                Text(
                    if (r.phase == "load") "Loading ${entry?.displayName ?: "the model"}…" else phaseLabel(r.phase) + "…",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (r.total > 0) LinearProgressIndicator(progress = { (r.done.toFloat() / r.total).coerceIn(0f, 1f) }, modifier = Modifier.widthIn(max = 300.dp))
            }
            TextButton(onClick = host::cancel, modifier = Modifier.testTag("gate-cancel")) { Text("Cancel") }
        }
        is ModelHost.Readiness.Failed -> Centered(modifier) {
            Text("Could not start ${entry?.displayName ?: "the model"}", style = MaterialTheme.typography.titleMedium)
            Text(r.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
            // a conversion again that downloads failed: the user starts it again, as before
            if (entry != null && manager.asksToReconvert(entry)) {
                Button(onClick = { manager.reconvert(entry) }, modifier = Modifier.testTag("gate-reconvert")) { Text(reconvertAction(manager.reconvertBytes(entry))) }
            } else {
                Button(onClick = host::prepare) { Text("Retry") }
            }
            if (onOpenModels != null) TextButton(onClick = onOpenModels) { Text("Choose another model") }
        }
    }
}

/** The model runtime could not be opened: no model can run, and why. */
@Composable
fun RuntimeUnavailable(reason: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Centered(modifier.testTag("runtime-unavailable")) {
        Icon(Icons.Outlined.CloudOff, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
        Text("Models are unavailable", style = MaterialTheme.typography.titleMedium)
        Text(
            reason.replaceFirstChar { it.uppercase() } + ".",
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(max = 460.dp),
        )
        OutlinedButton(onClick = onRetry, modifier = Modifier.testTag("runtime-retry")) { Text("Try again") }
    }
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/**
 * A slim line above the composer of a conversation whose model is not ready (a chat opened from
 * the history): what is missing and the one action that fixes it.
 */
@Composable
fun ModelStatusStrip(host: ModelHost, onOpenModels: (() -> Unit)?, modifier: Modifier = Modifier, onCancel: (() -> Unit)? = null) {
    val manager = koinInject<ModelManager>()
    val readiness by host.readiness.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val status by manager.status.collectAsStateWithLifecycle()
    val download = rememberDownloadFlow(remember(manager) { downloadStarter(manager) })
    val entry = selected
    val r = readiness
    if (r is ModelHost.Readiness.Ready || r is ModelHost.Readiness.Idle) return
    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().testTag("model-status"),
        ) {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val name = entry?.displayName ?: "the model"
                    val dl = status[entry?.id ?: ""] as? ModelStatus.Downloading
                    Text(
                        when (r) {
                            ModelHost.Readiness.NoModel -> "No chat model in the catalog yet."
                            ModelHost.Readiness.NeedsDownload -> "Download $name to continue this chat."
                            ModelHost.Readiness.NeedsReconvert -> "Convert $name again to continue this chat: it downloads its files again."
                            is ModelHost.Readiness.Preparing -> if (dl != null) "${phaseLabel(dl.phase)} $name…" else "Loading $name…"
                            is ModelHost.Readiness.Failed -> "Could not start $name: ${r.message}"
                            ModelHost.Readiness.Idle, is ModelHost.Readiness.Ready -> ""
                        },
                        style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    when (r) {
                        ModelHost.Readiness.NoModel -> if (onOpenModels != null) TextButton(onClick = onOpenModels) { Text("Models") }
                        ModelHost.Readiness.NeedsDownload -> if (entry != null) {
                            TextButton(onClick = { download(entry) }, enabled = entry.downloadable, modifier = Modifier.testTag("gate-download")) {
                                Text("Download · ${formatBytes(entry.bytes)}")
                            }
                        }
                        ModelHost.Readiness.NeedsReconvert -> if (entry != null) {
                            TextButton(onClick = { manager.reconvert(entry) }, modifier = Modifier.testTag("gate-reconvert")) {
                                Text(reconvertAction(manager.reconvertBytes(entry)))
                            }
                        }
                        is ModelHost.Readiness.Preparing -> TextButton(onClick = onCancel ?: host::cancel, modifier = Modifier.testTag("gate-cancel")) { Text("Cancel") }
                        is ModelHost.Readiness.Failed -> if (entry != null && manager.asksToReconvert(entry)) {
                            TextButton(onClick = { manager.reconvert(entry) }, modifier = Modifier.testTag("gate-reconvert")) { Text(reconvertAction(manager.reconvertBytes(entry))) }
                        } else {
                            TextButton(onClick = host::prepare) { Text("Retry") }
                        }
                        ModelHost.Readiness.Idle, is ModelHost.Readiness.Ready -> {}
                    }
                }
                if (r is ModelHost.Readiness.Preparing) {
                    val dl = status[entry?.id ?: ""] as? ModelStatus.Downloading
                    val f = dl?.fraction ?: if (r.total > 0) (r.done.toFloat() / r.total).coerceIn(0f, 1f) else null
                    if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp, bottom = 4.dp))
                    else LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp, bottom = 4.dp))
                }
            }
        }
    }
}
