package com.bitlakelab.cavchat.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.engine.InstallPhase
import com.bitlakelab.cavchat.models.ModelStatus

@Composable
fun StatusChip(status: ModelStatus, entry: CatalogEntry, served: Boolean?) {
    val (label, icon, tint) = when {
        status is ModelStatus.Installed -> Triple(if (status.loaded) "Ready · loaded" else "Downloaded", Icons.Outlined.CheckCircle, MaterialTheme.colorScheme.tertiary)
        status is ModelStatus.Downloading -> Triple(phaseLabel(status.phase), Icons.Outlined.CloudDownload, MaterialTheme.colorScheme.primary)
        status is ModelStatus.Failed -> Triple("Failed", Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error)
        entry.isSystem -> Triple("Built into the platform", Icons.Outlined.CheckCircle, MaterialTheme.colorScheme.outline)
        entry.isFileObject -> Triple("Stored in CAVS DB; no runtime engine for it yet", Icons.Outlined.CloudOff, MaterialTheme.colorScheme.outline)
        !entry.downloadable -> Triple("Not in the repository yet (${entry.status})", Icons.Outlined.CloudOff, MaterialTheme.colorScheme.outline)
        !entry.runnable -> Triple("Served; the runtime does not run it yet", Icons.Outlined.CloudDownload, MaterialTheme.colorScheme.outline)
        served == false -> Triple("Not served by the source", Icons.Outlined.CloudOff, MaterialTheme.colorScheme.outline)
        else -> Triple("Not downloaded", Icons.Outlined.CloudDownload, MaterialTheme.colorScheme.outline)
    }
    AssistChip(
        onClick = {}, label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        leadingIcon = { Icon(icon, null, Modifier.size(16.dp), tint = tint) },
        colors = AssistChipDefaults.assistChipColors(labelColor = tint),
    )
}

fun phaseLabel(phase: String): String = InstallPhase.label(phase)

/**
 * What an install is doing, in words: the step, where the bytes come from while they come in
 * ("Downloading from Ollama"), and how many of them. A model from a publisher (catalog v5) also
 * says which of its steps this is: download, verify, convert, check.
 */
fun progressText(status: ModelStatus.Downloading, entry: CatalogEntry? = null): String = buildString {
    val phase = status.phase
    val fromPublisher = entry?.sources?.isNotEmpty() == true
    if (fromPublisher) InstallPhase.step(phase)?.let { (n, of) -> append("Step $n of $of · ") }
    append(phaseLabel(phase))
    if (phase == InstallPhase.FETCH) entry?.sourceName?.let { append(" from $it") }
    if (InstallPhase.counted(phase) && status.total > 0) append(" · ${formatBytes(status.done)} of ${formatBytes(status.total)}")
}

@Composable
fun DownloadProgress(status: ModelStatus.Downloading, modifier: Modifier = Modifier, entry: CatalogEntry? = null) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val f = status.fraction
        if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            progressText(status, entry),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun InfoLine(icon: ImageVector, text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, Modifier.size(16.dp), tint = color)
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/**
 * Starts a download the way Gallery does: the licence first when the model asks for it, then a
 * warning when the device has less memory than the model wants.
 */
class DownloadStarter(
    val needsLicense: (CatalogEntry) -> Boolean,
    val acceptLicense: (CatalogEntry) -> Unit,
    val fitProblem: (CatalogEntry) -> String?,
    val download: (CatalogEntry) -> Unit,
)

@Composable
fun rememberDownloadFlow(starter: DownloadStarter): (CatalogEntry) -> Unit {
    var licenseFor by remember { mutableStateOf<CatalogEntry?>(null) }
    var fitFor by remember { mutableStateOf<Pair<CatalogEntry, String>?>(null) }
    fun afterLicense(e: CatalogEntry) {
        val problem = starter.fitProblem(e)
        if (problem != null) fitFor = e to problem else starter.download(e)
    }
    licenseFor?.let { e ->
        val uri = LocalUriHandler.current
        AlertDialog(
            onDismissRequest = { licenseFor = null },
            title = { Text("Licence") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${e.displayName} is distributed under the ${e.license?.id} licence. Read and accept its terms to download it.")
                    e.license?.url?.let { url -> TextButton(onClick = { uri.openUri(url) }) { Text("Read the terms") } }
                }
            },
            confirmButton = { TextButton(onClick = { starter.acceptLicense(e); licenseFor = null; afterLicense(e) }) { Text("Accept and download") } },
            dismissButton = { TextButton(onClick = { licenseFor = null }) { Text("Cancel") } },
        )
    }
    fitFor?.let { (e, problem) ->
        AlertDialog(
            onDismissRequest = { fitFor = null },
            icon = { Icon(Icons.Outlined.Memory, null) },
            title = { Text("Not enough memory") },
            text = { Text("$problem. It may fail to load or run slowly. Download anyway?") },
            confirmButton = { TextButton(onClick = { fitFor = null; starter.download(e) }) { Text("Download anyway") } },
            dismissButton = { TextButton(onClick = { fitFor = null }) { Text("Cancel") } },
        )
    }
    return { e -> if (starter.needsLicense(e)) licenseFor = e else afterLicense(e) }
}

val CardShape = RoundedCornerShape(20.dp)
