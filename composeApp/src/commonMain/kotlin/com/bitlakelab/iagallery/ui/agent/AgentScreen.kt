package com.bitlakelab.iagallery.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.platform.JsEngine
import com.bitlakelab.iagallery.ui.chat.ChatExtras
import com.bitlakelab.iagallery.ui.chat.ChatScreen
import org.koin.compose.koinInject

@Composable
fun AgentScreen(vm: AgentViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    var showSkills by remember { mutableStateOf(false) }
    val skills by vm.skills.skills.collectAsStateWithLifecycle()
    val disabled by vm.skills.disabled.collectAsStateWithLifecycle()
    ChatScreen(
        vm, onBack, onOpenModels,
        extras = ChatExtras(
            agentName = "Agent",
            header = {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(
                        onClick = { showSkills = true },
                        leadingIcon = { Icon(Icons.Outlined.Extension, null) },
                        label = { Text("Skills · ${skills.count { it.name !in disabled }} of ${skills.size} on") },
                    )
                }
            },
        ),
    )
    if (showSkills) SkillsSheet(vm) { showSkills = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SkillsSheet(vm: AgentViewModel, onDismiss: () -> Unit) {
    val skills by vm.skills.skills.collectAsStateWithLifecycle()
    val disabled by vm.skills.disabled.collectAsStateWithLifecycle()
    val adding by vm.adding.collectAsStateWithLifecycle()
    val js = koinInject<JsEngine>()
    var url by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Skills", style = MaterialTheme.typography.titleLarge)
            if (!js.available) {
                Text(
                    "This platform has no web view: skills whose script has no built-in version here (QR code, text spinner) cannot run.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(skills, key = { it.name }) { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name + if (s.builtIn) "" else " · custom", style = MaterialTheme.typography.titleSmall)
                            Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!s.builtIn) IconButton(onClick = { vm.remove(s) }) { Icon(Icons.Outlined.Delete, "Remove") }
                        Switch(s.name !in disabled, { vm.setEnabled(s, it) })
                    }
                }
            }
            HorizontalDivider()
            Text("Add a skill from a URL", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = url, onValueChange = { url = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("https://…/my-skill (the directory holding SKILL.md)") },
            )
            adding?.takeIf { it != "…" }?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { confirm = true }, enabled = url.startsWith("http") && adding != "…") { Text(if (adding == "…") "Adding…" else "Add") }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Add a third-party skill?") },
            text = {
                Text(
                    "Skills from other people are not reviewed by this app. Their instructions steer the model and their scripts run " +
                        "in a web view on this device. Do not give them personal data, tokens or keys.",
                )
            },
            confirmButton = { TextButton(onClick = { confirm = false; vm.addFromUrl(url) { url = "" } }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}
