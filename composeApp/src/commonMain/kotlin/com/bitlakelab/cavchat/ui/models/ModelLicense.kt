package com.bitlakelab.cavchat.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.catalog.CatalogEntry

/** How a model's licence reads in a list: its name, or a plain word when the catalog gives none. */
fun licenseLabel(e: CatalogEntry): String = e.license?.id?.takeIf { it.isNotBlank() } ?: "Licence"

/**
 * [entry]'s licence: its name and link from the catalog, and the text its publisher ships with
 * the model (the Ollama licence layer, the Hugging Face licence file), which [load] reads through
 * the runtime. Most Hugging Face repositories ship no licence file: then the catalog's
 * `license_url` opens in the browser instead, and the dialog closes. With neither, the dialog
 * says so.
 */
@Composable
fun LicenseDialog(entry: CatalogEntry, load: suspend (CatalogEntry) -> String?, onDismiss: () -> Unit) {
    var text by remember(entry.id) { mutableStateOf<String?>(null) }
    var loading by remember(entry.id) { mutableStateOf(true) }
    val uri = LocalUriHandler.current
    LaunchedEffect(entry.id) {
        text = runCatching { load(entry) }.getOrNull()
        loading = false
        val url = entry.license?.url
        if (text == null && url != null) {
            runCatching { uri.openUri(url) }
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Gavel, null) },
        title = { Text("${entry.displayName} licence") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("license-dialog")) {
                val name = entry.license?.id
                Text(
                    buildString {
                        append(if (name != null) "${entry.displayName} is distributed under the $name licence" else "${entry.displayName} comes with its publisher's licence")
                        entry.sourceName?.let { append(", as published on $it") }
                        append(".")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                when {
                    loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    text != null -> Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(8.dp)) {
                        SelectionContainer {
                            Text(
                                text.orEmpty(),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(12.dp).testTag("license-text"),
                            )
                        }
                    }
                    entry.license?.url == null -> Text(
                        "The licence text is not available right now.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("license-close")) { Text("Close") } },
        dismissButton = entry.license?.url?.let { url -> { TextButton(onClick = { uri.openUri(url) }) { Text("Open the terms") } } },
    )
}
