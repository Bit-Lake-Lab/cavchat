package com.bitlakelab.cavchat.ui.models

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.DeviceFit
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.engine.LinkErrors
import com.bitlakelab.cavchat.models.LinkAdder
import com.bitlakelab.cavchat.models.ModelManager

/**
 * Adds a model from a link: paste it, see what it holds (its size, its licence, whether it fits)
 * or why it cannot be used, and install it. Nothing is downloaded before Install.
 */
@Composable
fun AddModelDialog(manager: ModelManager, onUse: (CatalogEntry) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val adder = remember(manager) { LinkAdder(scope, manager::resolveLink) }
    val state by adder.state.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Link, null) },
        title = { Text("Add a model from a link") },
        text = {
            Column(Modifier.fillMaxWidth().testTag("add-model-dialog"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (val s = state) {
                    LinkAdder.State.Asking -> AskLink(text, { text = it }) { adder.check(text) }
                    is LinkAdder.State.Checking -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Text("Checking what the link holds. Nothing is downloaded yet.", modifier = Modifier.testTag("add-model-checking"))
                    }
                    is LinkAdder.State.Choosing -> {
                        Text("This link holds several models. Choose one:")
                        LazyColumn(Modifier.heightIn(max = 340.dp)) {
                            items(s.report.variants, key = { it.file }) { v ->
                                Column(
                                    Modifier.fillMaxWidth().clickable(role = Role.Button) { adder.choose(v.file) }
                                        .padding(vertical = 8.dp).testTag("add-model-file-${v.file}"),
                                ) {
                                    Text(v.file, style = MaterialTheme.typography.bodyMedium)
                                    val facts = listOfNotNull(formatBytes(v.bytes).takeIf { v.bytes > 0 }, "suggested".takeIf { v.suggested })
                                    if (facts.isNotEmpty()) Faint(facts.joinToString(" · "))
                                }
                            }
                        }
                    }
                    is LinkAdder.State.Ready -> Found(s, manager, adder::others)
                    is LinkAdder.State.Refused -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                            Text(s.why, modifier = Modifier.testTag("add-model-refused"))
                        }
                        if (s.suggestions.isNotEmpty()) {
                            Text("Its page links to these models:")
                            Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                                s.suggestions.forEach { url ->
                                    Text(
                                        url, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { text = url; adder.check(url) }
                                            .padding(vertical = 8.dp).testTag("add-model-suggestion"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (val s = state) {
                LinkAdder.State.Asking -> TextButton(onClick = { adder.check(text) }, enabled = text.isNotBlank(), modifier = Modifier.testTag("add-model-check")) { Text("Check") }
                is LinkAdder.State.Ready -> TextButton(
                    onClick = {
                        val entry = s.report.entry(s.ask)
                        onDismiss()
                        if (s.report.installed) onUse(entry) else manager.addFromLink(entry)
                    },
                    modifier = Modifier.testTag("add-model-install"),
                ) { Text(if (s.report.installed) "Use it" else "Install") }
                is LinkAdder.State.Refused, is LinkAdder.State.Choosing ->
                    TextButton(onClick = adder::edit, modifier = Modifier.testTag("add-model-another")) { Text("Another link") }
                is LinkAdder.State.Checking -> {}
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AskLink(text: String, onText: (String) -> Unit, onCheck: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Text("Paste ${LinkErrors.ACCEPTS}. It is checked before anything is downloaded.", style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        text, onText, singleLine = true, placeholder = { Text("https://huggingface.co/…") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onGo = { onCheck() }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("add-model-link"),
    )
}

/** What the link holds, for the user to decide. */
@Composable
private fun Found(s: LinkAdder.State.Ready, manager: ModelManager, onOthers: () -> Unit) {
    val report = s.report
    val entry = remember(s) { report.entry(s.ask) }
    val uri = LocalUriHandler.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().testTag("add-model-found")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(report.name, style = MaterialTheme.typography.titleMedium)
            Faint(ModelTrait.badges(entry).joinToString(" · ") { it.label }.ifEmpty { "Text" })
            Faint(
                listOfNotNull(
                    "Downloads ${formatBytes(report.downloadBytes)}".takeIf { report.downloadBytes > 0 },
                    report.installedBytes.takeIf { it > 0 }?.let { "${formatBytes(it)} installed" },
                    entry.sourceName?.let { "from $it" },
                ).joinToString(" · "),
            )
            Faint(report.license?.let { "Licence: $it" } ?: "Its page names no licence")
            report.page?.let { page -> TextButton(onClick = { runCatching { uri.openUri(page) } }) { Text("Open its page") } }
            if (report.variants.size > 1) TextButton(onClick = onOthers, modifier = Modifier.testTag("add-model-others")) { Text("Choose another of its ${report.variants.size} files") }
        }
    }
    val memory = manager.fit(entry).takeIf { it is DeviceFit.Result.TooLittleRam }?.let { DeviceFit.describe(it) + ": it may fail to load or run slowly." }
    (report.warnings() + listOfNotNull(memory)).forEach { w ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("add-model-warning")) {
            Icon(Icons.Outlined.WarningAmber, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
            Text(w, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (!report.installed) Faint("CavChat has not tried this model: how well it answers depends on it.")
}

@Composable
private fun Faint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
