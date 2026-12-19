package com.bitlakelab.cavchat.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.feature.agent.Skill
import com.bitlakelab.cavchat.platform.PickKind
import com.bitlakelab.cavchat.platform.rememberFilePicker
import com.bitlakelab.cavchat.platform.rememberFolderPicker
import com.bitlakelab.cavchat.ui.common.Banner
import com.bitlakelab.cavchat.ui.common.BannerKind
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.SectionHeader
import com.bitlakelab.cavchat.ui.common.centeredContent

/**
 * Settings › Skills, as in ChatGPT and Claude: what each skill does, on or off, the built-in ones
 * and those added (a SKILL.md, a folder, a zip or a link), which can be removed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkillsScreen(vm: SkillsViewModel, onBack: () -> Unit) {
    val skills by vm.skills.collectAsStateWithLifecycle()
    val disabled by vm.disabled.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var askUrl by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Skill?>(null) }
    val pickMd = rememberFilePicker(PickKind.Text) { vm.addFile(it) }
    val pickZip = rememberFilePicker(PickKind.Zip) { vm.addZip(it) }
    val pickFolder = rememberFolderPicker { vm.addFolder(it) }

    Scaffold(
        topBar = {
            GalleryTopBar("Skills", onBack = onBack, actions = {
                AddSkill(busy, onFile = pickMd, onZip = pickZip, onFolder = pickFolder, onUrl = { askUrl = true })
            })
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).centeredContent().testTag("skills-list"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Text(
                    "A skill gives a model instructions, and sometimes a script, for one kind of task. Models that use tools pick an " +
                        "enabled skill by themselves; with any model, type / in the chat to use one.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            message?.let { m ->
                item {
                    Banner(
                        m.text, kind = if (m.error) BannerKind.Warning else BannerKind.Info, action = "Dismiss", onAction = vm::dismissMessage,
                        modifier = Modifier.padding(bottom = 8.dp).testTag(if (m.error) "skill-error" else "skill-message"),
                    )
                }
            }
            val added = skills.filterNot { it.builtIn }
            if (added.isNotEmpty()) {
                item { SectionHeader("Added") }
                items(added, key = { "c:" + it.name }) { s ->
                    SkillRow(s, on = s.name !in disabled, runsHere = vm.runsHere(s), onToggle = { vm.setEnabled(s, it) }, onRemove = { removing = s })
                }
            }
            item { SectionHeader("Built-in") }
            items(skills.filter { it.builtIn }, key = { "b:" + it.name }) { s ->
                SkillRow(s, on = s.name !in disabled, runsHere = vm.runsHere(s), onToggle = { vm.setEnabled(s, it) }, onRemove = null)
            }
        }
    }
    if (askUrl) UrlDialog(onDismiss = { askUrl = false }) { url -> askUrl = false; vm.addUrl(url) }
    removing?.let { s ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove \u201C${s.name}\u201D?") },
            text = { Text("Its files are deleted from this device. You can add it again later.") },
            confirmButton = {
                TextButton(onClick = { removing = null; vm.remove(s) }, modifier = Modifier.testTag("skill-delete-confirm")) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AddSkill(busy: Boolean, onFile: () -> Unit, onZip: () -> Unit, onFolder: (() -> Unit)?, onUrl: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Button(onClick = { open = true }, enabled = !busy, modifier = Modifier.padding(end = 8.dp).testTag("add-skill")) {
            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
            Text(if (busy) "Adding…" else "Add skill", Modifier.padding(start = 6.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("A SKILL.md file") }, leadingIcon = { Icon(Icons.Outlined.Description, null) },
                onClick = { open = false; onFile() }, modifier = Modifier.testTag("add-skill-file"),
            )
            if (onFolder != null) {
                DropdownMenuItem(
                    text = { Text("A folder") }, leadingIcon = { Icon(Icons.Outlined.Folder, null) },
                    onClick = { open = false; onFolder() }, modifier = Modifier.testTag("add-skill-folder"),
                )
            }
            DropdownMenuItem(
                text = { Text("A zip file") }, leadingIcon = { Icon(Icons.Outlined.FolderZip, null) },
                onClick = { open = false; onZip() }, modifier = Modifier.testTag("add-skill-zip"),
            )
            DropdownMenuItem(
                text = { Text("From a link") }, leadingIcon = { Icon(Icons.Outlined.Link, null) },
                onClick = { open = false; onUrl() }, modifier = Modifier.testTag("add-skill-url"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillRow(s: Skill, on: Boolean, runsHere: Boolean, onToggle: (Boolean) -> Unit, onRemove: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().testTag("skill-${s.name}")) {
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(36.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Extension, null, Modifier.size(20.dp)) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(s.name, style = MaterialTheme.typography.titleSmall)
                if (s.description.isNotBlank()) {
                    Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (s.needsTools) Tag("Needs a model that uses tools")
                    if (!runsHere) Tag("Needs a web view: not on this device", warn = true)
                    if (!s.builtIn && s.url != null) Tag("From ${s.url.substringAfterLast('/').ifBlank { s.url }}")
                }
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.testTag("skill-delete-${s.name}")) { Icon(Icons.Outlined.DeleteOutline, "Remove ${s.name}") }
            }
            Switch(checked = on, onCheckedChange = onToggle, modifier = Modifier.testTag("skill-toggle-${s.name}"))
        }
        HorizontalDivider()
    }
}

@Composable
private fun Tag(text: String, warn: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text, style = MaterialTheme.typography.labelSmall,
            color = if (warn) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun UrlDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a skill from a link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The link to a skill's folder or to its SKILL.md.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = url, onValueChange = { url = it }, singleLine = true, placeholder = { Text("https://…/my-skill") },
                    modifier = Modifier.fillMaxWidth().testTag("skill-url-field"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(url.trim()) }, enabled = url.isNotBlank(), modifier = Modifier.testTag("skill-url-add")) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
