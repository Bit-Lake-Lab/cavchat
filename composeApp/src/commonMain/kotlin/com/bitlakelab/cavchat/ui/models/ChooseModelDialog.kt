package com.bitlakelab.cavchat.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.models.ModelHost

/**
 * Which of the installed models answers the message about to go, when there are several and none
 * was chosen: the one picked loads. The one used last comes first.
 */
@Composable
fun ChooseModelDialog(host: ModelHost, lastUsed: String, onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    val models = remember(lastUsed) { host.installed.sortedByDescending { it.id == lastUsed } }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("choose-model"),
        title = { Text("Which model answers?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(models, key = { it.id }) { e ->
                    Surface(
                        onClick = { onChoose(e.id) }, shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth().testTag("choose-${e.id}"),
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(e.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(formatBytes(e.bytes), "used last".takeIf { e.id == lastUsed }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
