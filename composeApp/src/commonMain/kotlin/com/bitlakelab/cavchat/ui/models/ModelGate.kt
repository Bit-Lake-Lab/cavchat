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
import org.koin.compose.koinInject

fun downloadStarter(manager: ModelManager) = DownloadStarter(
    manager::needsLicense, manager::acceptLicense,
    { e -> manager.fit(e).takeIf { it is DeviceFit.Result.TooLittleRam }?.let { DeviceFit.describe(it) } },
    manager::download,
)

/**
 * The model picker in a feature's top bar: the models on this device first, each with its size
 * and what it takes (images, audio, tools, thinking), then those that can be downloaded, and a
 * way to the model manager ([onOpenModels]). The choice is the feature's (and the open chat's).
 */
@Composable
fun ModelSelectorChip(host: ModelHost, compact: Boolean = false, onOpenModels: (() -> Unit)? = null) {
    val models by host.models.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val manager = koinInject<ModelManager>()
    val status by manager.status.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val (installed, others) = models.partition { status[it.id] is ModelStatus.Installed }
    Box {
        TextButton(
            onClick = { open = true },
            // compact: under a screen's title, inside the top bar's height
            modifier = Modifier.widthIn(max = 300.dp).let { if (compact) it.height(28.dp) else it }.testTag("model-selector"),
            contentPadding = if (compact) PaddingValues(0.dp) else PaddingValues(start = 12.dp, end = 6.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        ) {
            Text(
                selected?.displayName ?: "Choose a model", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
            )
            Icon(Icons.Outlined.KeyboardArrowDown, "Choose the model", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.widthIn(min = 280.dp, max = 380.dp)) {
            if (installed.isNotEmpty()) MenuLabel("On this device")
            installed.forEach { m -> ModelRow(m, selected?.id == m.id, status[m.id]) { host.select(m.id); open = false } }
            if (others.isNotEmpty()) MenuLabel("Download")
            others.forEach { m -> ModelRow(m, selected?.id == m.id, status[m.id]) { host.select(m.id); open = false } }
            if (models.isEmpty()) MenuLabel("No model for this feature in the catalog")
            if (onOpenModels != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = { Text("Get more models") }, leadingIcon = { Icon(Icons.Outlined.Inventory2, null, Modifier.size(20.dp)) },
                    onClick = { open = false; onOpenModels() }, modifier = Modifier.testTag("more-models"),
                )
            }
        }
    }
}

@Composable
private fun MenuLabel(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelRow(m: CatalogEntry, chosen: Boolean, status: ModelStatus?, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(m.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val what = when (status) {
                    is ModelStatus.Downloading -> phaseLabel(status.phase)
                    is ModelStatus.Failed -> "Failed: " + status.message
                    else -> if (status !is ModelStatus.Installed && !m.downloadable) "Not in the repository yet" else null
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    if (m.bytes > 0) Badge(formatBytes(m.bytes), plain = true)
                    if (m.has(Capability.IMAGE)) Badge("Image")
                    if (m.has(Capability.AUDIO)) Badge("Audio")
                    if (m.has(Capability.TOOLS)) Badge("Tools")
                    if (m.has(Capability.THINKING)) Badge("Thinking")
                }
                if (what != null) {
                    Text(what, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        leadingIcon = {
            Icon(
                when {
                    chosen -> Icons.Outlined.Check
                    status is ModelStatus.Installed -> Icons.Outlined.PhoneAndroid
                    else -> Icons.Outlined.CloudDownload
                },
                null, Modifier.size(18.dp),
                tint = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        onClick = onClick,
    )
}

@Composable
private fun Badge(text: String, plain: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (plain) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (plain) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSecondaryContainer,
    ) { Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) }
}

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
    val entry = selected
    when (val r = readiness) {
        is ModelHost.Readiness.Ready -> {}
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { download(entry) }, enabled = entry.downloadable, modifier = Modifier.testTag("gate-download")) {
                            Text("Download and start")
                        }
                        if (onOpenModels != null) TextButton(onClick = onOpenModels) { Text("Other models") }
                    }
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
            if (onOpenModels != null) TextButton(onClick = onOpenModels) { Text("Choose another model") }
        }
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
fun ModelStatusStrip(host: ModelHost, onOpenModels: (() -> Unit)?, modifier: Modifier = Modifier) {
    val manager = koinInject<ModelManager>()
    val readiness by host.readiness.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val status by manager.status.collectAsStateWithLifecycle()
    val download = rememberDownloadFlow(remember(manager) { downloadStarter(manager) })
    val entry = selected
    val r = readiness
    if (r is ModelHost.Readiness.Ready) return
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
                            is ModelHost.Readiness.Preparing -> if (dl != null) "${phaseLabel(dl.phase)} $name…" else "Loading $name…"
                            is ModelHost.Readiness.Failed -> "Could not start $name: ${r.message}"
                            is ModelHost.Readiness.Ready -> ""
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
                        is ModelHost.Readiness.Preparing -> if (dl != null) TextButton(onClick = { entry?.let(manager::cancel) }) { Text("Cancel") }
                        is ModelHost.Readiness.Failed -> TextButton(onClick = host::prepare) { Text("Retry") }
                        is ModelHost.Readiness.Ready -> {}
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
