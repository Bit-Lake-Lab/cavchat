package com.bitlakelab.cavchat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.AppInfo
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.resources.report_help_section
import com.bitlakelab.cavchat.settings.AppSettings
import com.bitlakelab.cavchat.settings.ThemeMode
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.SectionHeader
import com.bitlakelab.cavchat.ui.common.centeredContent
import com.bitlakelab.cavchat.ui.support.ReportProblemLauncher
import com.bitlakelab.cavchat.ui.support.ReportProblemRow
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/**
 * Settings, as in the big chat apps: account, appearance, the model new chats start with,
 * skills, voice, storage and about (with the models' licences). The runtime is always CAVS Mesh:
 * there is nothing to choose about it.
 */
@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit, onOpenSkills: () -> Unit = {}) {
    val s by vm.settings.collectAsStateWithLifecycle()
    Scaffold(topBar = { GalleryTopBar("Settings", onBack = onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).centeredContent().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AccountSection()

            Divider()
            SectionHeader("Appearance")
            Choice(
                options = listOf(ThemeMode.System to "System", ThemeMode.Light to "Light", ThemeMode.Dark to "Dark"),
                selected = s.theme, onSelect = { m -> vm.update { it.copy(theme = m) } },
            )

            Divider()
            SectionHeader("Default model")
            DefaultModel(vm, s)

            Divider()
            SectionHeader("Skills")
            SkillsRow(vm, onOpenSkills)

            Divider()
            SectionHeader("Files")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Let models create files", modifier = Modifier.weight(1f))
                Switch(checked = s.createFiles, onCheckedChange = { v -> vm.update { it.copy(createFiles = v) } }, modifier = Modifier.testTag("settings-create-files"))
            }
            Note("Web pages, spreadsheets, documents and code, kept with the chat on this device. Pages run beside the chat, without internet unless you allow it.")

            Divider()
            SectionHeader("Voice")
            SpeechSettings(vm, s)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Read answers aloud", modifier = Modifier.weight(1f))
                Switch(checked = s.readAloud, onCheckedChange = { v -> vm.update { it.copy(readAloud = v) } })
            }
            var lang by remember(s.language) { mutableStateOf(s.language) }
            OutlinedTextField(
                value = lang, onValueChange = { lang = it; vm.update { st -> st.copy(language = it.trim()) } },
                label = { Text("Speech language (BCP 47)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )

            Divider()
            SectionHeader("CavCode")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Direct connections", modifier = Modifier.weight(1f))
                Switch(
                    checked = s.directConnections,
                    onCheckedChange = { v -> vm.update { it.copy(directConnections = v) } },
                    modifier = Modifier.testTag("settings-direct-connections"),
                )
            }
            Note("Connect straight to your computer when it's on the same network. Always end-to-end encrypted.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Find my computers on this network", modifier = Modifier.weight(1f))
                Switch(
                    checked = s.findComputersNearby,
                    onCheckedChange = { v -> vm.update { it.copy(findComputersNearby = v) } },
                    modifier = Modifier.testTag("settings-find-computers-nearby"),
                )
            }
            Note("Reach your computers on this network even without internet. Only computers signed in to your account can answer.")

            Divider()
            SectionHeader("Storage")
            Storage(vm)

            if (koinInject<ReportProblemLauncher>().available) {
                Divider()
                SectionHeader(stringResource(Res.string.report_help_section))
                ReportProblemRow(screen = "settings")
            }

            Divider()
            SectionHeader("About")
            About(vm)
        }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(vertical = 8.dp))

/** The model a new chat starts with: one on this device, or the one used last. */
@Composable
private fun DefaultModel(vm: SettingsViewModel, s: AppSettings) {
    val models by vm.chatModels.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val current = models.firstOrNull { it.id == s.defaultModel }
    Text(
        "New chats start with this model. Pick and download models from the model menu at the top of the chat.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Box {
        Surface(
            onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("default-model"),
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    current?.displayName ?: if (s.defaultModel.isBlank()) "The one used last" else "${s.defaultModel} (not on this device)",
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f),
                )
                Icon(Icons.Outlined.ExpandMore, null)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("The one used last") }, onClick = { open = false; vm.setDefaultModel("") },
                modifier = Modifier.testTag("default-model-last"),
            )
            if (models.isEmpty()) {
                DropdownMenuItem(text = { Text("No model on this device yet") }, onClick = {}, enabled = false)
            }
            models.forEach { e ->
                DropdownMenuItem(
                    text = { Text(e.displayName) }, onClick = { open = false; vm.setDefaultModel(e.id) },
                    modifier = Modifier.testTag("default-model-${e.id}"),
                )
            }
        }
    }
}

@Composable
private fun SkillsRow(vm: SettingsViewModel, onOpen: () -> Unit) {
    val (on, all) = vm.skillCount.collectAsStateWithLifecycle().value
    Surface(
        onClick = onOpen, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag("settings-skills"),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Extension, null)
            Column(Modifier.weight(1f)) {
                Text("Skills", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (all == 0) "Instructions and scripts models can use" else "$on of $all on · models that use tools pick them by themselves",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
        }
    }
}

/** Where the models are and the space they take; the previous version's space, freed on request. */
@Composable
private fun Storage(vm: SettingsViewModel) {
    val installed by vm.installed.collectAsStateWithLifecycle()
    val refresh by vm.refresh.collectAsStateWithLifecycle()
    val previous by vm.previousState.collectAsStateWithLifecycle()
    val freed by vm.freed.collectAsStateWithLifecycle()
    val total = installed.sumOf { it.second }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("storage-models")) {
        Icon(Icons.Outlined.Folder, null, Modifier.padding(top = 2.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (installed.isEmpty()) "No models on this device" else "${installed.size} model${if (installed.size == 1) "" else "s"} · ${formatBytes(total)}",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(vm.modelsFolder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (vm.sharedWithCode) {
                Text(
                    "Shared with CavCode: a model downloaded or removed in either app is there for both.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = vm::refreshCatalog, enabled = refresh !is CatalogRepository.RefreshState.Running, modifier = Modifier.testTag("refresh-catalog")) {
            Text("Check for new models")
        }
        Text(
            when (val r = refresh) {
                CatalogRepository.RefreshState.Idle -> ""
                CatalogRepository.RefreshState.Running -> "Checking…"
                is CatalogRepository.RefreshState.Done -> "${r.models} models in the catalog"
                is CatalogRepository.RefreshState.Failed -> "Could not check: ${r.message}"
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
        )
    }
    freed?.let { bytes ->
        Text(
            if (bytes > 0) "Freed ${formatBytes(bytes)} used by the previous version." else "The previous version's space could not be freed now.",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("freed-previous"),
        )
    }
    when {
        previous.canFree -> FreePrevious(previous.bytes, previous.notInCatalog, vm::freePrevious)
        previous.present && previous.inUse -> Note("The previous version of CavChat is still open: close it to free the ${formatBytes(previous.bytes)} it uses.")
        previous.present && previous.waiting.isNotEmpty() ->
            Note("Moving ${previous.waiting.size} model${if (previous.waiting.size == 1) "" else "s"} from the previous version into the shared folder…")
    }
}

@Composable
private fun FreePrevious(bytes: Long, lost: List<String>, onFree: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Free ${formatBytes(bytes)} used by the previous version", style = MaterialTheme.typography.bodyLarge)
            Text(
                "It kept its own copies of the models; they are in the shared folder now.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = { confirm = true }, modifier = Modifier.testTag("free-previous")) { Text("Free") }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Free ${formatBytes(bytes)}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The previous version's model folder is deleted. Your chats and the models in the shared folder stay.")
                    if (lost.isNotEmpty()) {
                        Text(
                            "These models are not in the catalog and will be gone: ${lost.joinToString()}.",
                            color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("free-previous-lost"),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirm = false; onFree() }, modifier = Modifier.testTag("free-previous-confirm")) {
                    Text("Free", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The app, the device, and the licences: the app's and those of the models on this device. */
@Composable
private fun About(vm: SettingsViewModel, actions: PlatformActions = koinInject()) {
    val installed by vm.installed.collectAsStateWithLifecycle()
    Text("${AppInfo.NAME} ${AppInfo.VERSION}", style = MaterialTheme.typography.bodyMedium)
    Text("${vm.platform.description} · RAM ${formatBytes(vm.platform.totalRamBytes)}", style = MaterialTheme.typography.bodySmall)
    Text("Chats and settings: ${vm.platform.dataDir}", style = MaterialTheme.typography.bodySmall)
    Text("Licences", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    Note("CavChat is built on open-source software. Features and assets are ported from Google AI Edge Gallery (Apache License 2.0). Models run on CAVS Mesh.")
    if (installed.isNotEmpty()) {
        val models = koinInject<com.bitlakelab.cavchat.models.ModelManager>()
        var reading by remember { mutableStateOf<CatalogEntry?>(null) }
        Note("Each model carries its own licence:")
        installed.forEach { (e, _) ->
            // a model from a publisher: the licence text it ships; else the catalog's link
            LicenceRow(e) { if (e.sourceName != null) reading = e else e.license?.url?.let(actions::openUrl) }
        }
        reading?.let { e -> com.bitlakelab.cavchat.ui.models.LicenseDialog(e, models::licenseText) { reading = null } }
    }
}

@Composable
private fun LicenceRow(e: CatalogEntry, open: () -> Unit) {
    val url = e.license?.url ?: e.sourceName
    Row(
        Modifier.fillMaxWidth().let { if (url != null) it.clickable { open() } else it }.padding(vertical = 4.dp).testTag("licence-${e.id}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(e.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(e.license?.id ?: "licence not stated", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (url != null) Icon(Icons.Outlined.OpenInNew, "Open the licence", Modifier.size(16.dp))
    }
}

@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (value, label) ->
            SegmentedButton(
                selected = value == selected, onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label) }
        }
    }
}
