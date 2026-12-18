package com.bitlakelab.iagallery.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import com.bitlakelab.iagallery.platform.rememberClipboard
import com.bitlakelab.iagallery.platform.rememberTextSharer
import com.bitlakelab.iagallery.settings.Accelerator
import com.bitlakelab.iagallery.ui.models.ModelGateStatus
import com.bitlakelab.iagallery.ui.models.ModelStatusStrip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import com.bitlakelab.iagallery.feature.chat.MessageRole
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.catalog.Capability
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.feature.chat.ChatMessageRecord
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.common.Shortcut
import com.bitlakelab.iagallery.ui.common.ShortcutHandler
import com.bitlakelab.iagallery.ui.models.ModelSelectorChip

/** Hooks a feature can add to the chat screen: composer buttons, per-message extras, read aloud. */
class ChatExtras(
    val composerActions: @Composable RowScope.(send: (String) -> Unit, append: (String) -> Unit) -> Unit = { _, _ -> },
    val messageExtra: @Composable (ChatMessageRecord) -> Unit = {},
    val onSpeak: ((String) -> Unit)? = null,
    val header: @Composable ColumnScope.(CatalogEntry) -> Unit = {},
    val agentName: String = "Model",
)

@Composable
fun ChatScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    extras: ChatExtras = ChatExtras(),
) {
    val feature = vm.feature
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val selected by vm.host.selected.collectAsStateWithLifecycle()
    val readiness by vm.host.readiness.collectAsStateWithLifecycle()
    var showConfig by remember { mutableStateOf(false) }
    ShortcutHandler { k ->
        when (k) {
            Shortcut.NewChat -> { vm.newChat(); true }
            Shortcut.SearchChats -> false // the sidebar's search
            Shortcut.Stop -> if (busy) { vm.stop(); true } else false
        }
    }
    // the sidebar highlights the conversation on screen
    val sessions = org.koin.compose.koinInject<com.bitlakelab.iagallery.feature.chat.ConversationStore>().sessions
    androidx.compose.runtime.DisposableEffect(conversation.id) {
        sessions.shown(conversation.id)
        onDispose { sessions.shown(null) }
    }
    val home = feature.taskId == com.bitlakelab.iagallery.tasks.TaskId.LLM_CHAT
    var confirmDelete by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            GalleryTopBar(
                feature.title, onBack = onBack,
                below = if (home) null else ({ ModelSelectorChip(vm.host, compact = true, onOpenModels = onOpenModels) }),
                titleContent = if (home) ({ ModelSelectorChip(vm.host, onOpenModels = onOpenModels) }) else null,
                actions = {
                    IconButton(onClick = vm::newChat, modifier = Modifier.testTag("chat-new")) { Icon(Icons.Outlined.AddComment, "New chat") }
                    ChatMenu(
                        hasModel = selected != null, hasMessages = conversation.messages.isNotEmpty(),
                        onSettings = { showConfig = true }, onExport = vm::exportMarkdown, onDelete = { confirmDelete = true },
                    )
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            ChatBody(vm, selected, conversation.messages, busy, readiness, extras, onOpenModels)
        }
    }
    val e = selected
    if (showConfig && e != null) {
        ConfigDialog(e, vm.config(e), onDismiss = { showConfig = false }, onSave = { vm.setConfig(e, it) })
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this chat?") },
            text = { Text("\u201C${conversation.title}\u201D and its attachments are removed from this device.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.deleteCurrent() }, modifier = Modifier.testTag("confirm-delete")) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** The chat's ⋮ menu: the model's settings, export, delete. */
@Composable
private fun ChatMenu(hasModel: Boolean, hasMessages: Boolean, onSettings: () -> Unit, onExport: () -> String, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val copy = rememberClipboard()
    val share = rememberTextSharer()
    val touch = com.bitlakelab.iagallery.ui.common.touchFirst
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("chat-menu")) { Icon(Icons.Outlined.MoreVert, "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Model settings") }, leadingIcon = { Icon(Icons.Outlined.Tune, null) }, enabled = hasModel,
                onClick = { open = false; onSettings() }, modifier = Modifier.testTag("chat-settings"),
            )
            DropdownMenuItem(
                text = { Text("Copy chat as Markdown") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, enabled = hasMessages,
                onClick = { open = false; copy(onExport()) },
            )
            if (touch) {
                DropdownMenuItem(
                    text = { Text("Share chat") }, leadingIcon = { Icon(Icons.Outlined.Share, null) }, enabled = hasMessages,
                    onClick = { open = false; share(onExport()) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Delete chat", color = if (hasMessages) MaterialTheme.colorScheme.error else Color.Unspecified) },
                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = if (hasMessages) MaterialTheme.colorScheme.error else LocalContentColor.current) },
                enabled = hasMessages, onClick = { open = false; onDelete() }, modifier = Modifier.testTag("chat-delete"),
            )
        }
    }
}

@Composable
private fun ChatBody(
    vm: ChatViewModel,
    entry: CatalogEntry?,
    messages: List<ChatMessageRecord>,
    busy: Boolean,
    readiness: ModelHost.Readiness,
    extras: ChatExtras,
    onOpenModels: () -> Unit,
) {
    val feature = vm.feature
    var text by rememberSaveable { mutableStateOf("") }
    val attachments = remember { mutableStateListOf<PendingAttachment>() }
    val unsupported by vm.support.unsupported.collectAsStateWithLifecycle()
    val gpuFailed by vm.gpuFailed.collectAsStateWithLifecycle()
    fun can(capability: String) = entry != null && entry.has(capability) && capability !in unsupported[entry.id].orEmpty()
    val ready = readiness is ModelHost.Readiness.Ready && entry != null
    val supported = feature.requires == null || can(feature.requires)
    val images = feature.images && can(Capability.IMAGE)
    val audio = feature.audio && can(Capability.AUDIO)
    fun send(t: String) {
        vm.send(t, attachments.toList()); text = ""; attachments.clear()
    }
    fun append(t: String) { text = if (text.isBlank()) t else "$text $t" }
    val voice = org.koin.compose.koinInject<com.bitlakelab.iagallery.feature.voice.VoiceService>()
    val voiceError by voice.error.collectAsStateWithLifecycle()
    val readAloud by org.koin.compose.koinInject<com.bitlakelab.iagallery.settings.SettingsRepository>().settings
        .collectAsStateWithLifecycle().let { s -> remember { derivedStateOf { s.value.readAloud } } }
    // Settings › Speech › Read answers aloud: an answer that just finished is read
    val launchDownload = org.koin.compose.koinInject<com.bitlakelab.iagallery.LaunchRequests>().autoDownload
    var wasBusy by remember { mutableStateOf(busy) }
    LaunchedEffect(busy) {
        if (wasBusy && !busy && readAloud) {
            messages.lastOrNull()?.takeIf { it.role == MessageRole.Assistant && it.text.isNotBlank() }?.let { voice.read(it.text, allowDownload = launchDownload) }
        }
        wasBusy = busy
    }
    Column(Modifier.fillMaxSize()) {
        if (ready && entry != null) {
            if (!supported) {
                val what = if (feature.requires == Capability.IMAGE) "images" else "audio"
                Banner(
                    if (entry.has(feature.requires!!)) {
                        "${entry.displayName} takes $what, but this runtime does not run it yet: not supported by this model yet."
                    } else {
                        "${entry.displayName} does not take $what: not supported by this model yet. Pick another model."
                    },
                    kind = BannerKind.Warning, modifier = Modifier.padding(12.dp),
                )
            } else if (!entry.runnable) {
                Banner("The catalog marks ${entry.displayName} as ${entry.status}: the runtime may not run it yet.", kind = BannerKind.Warning, modifier = Modifier.padding(12.dp))
            }
            extras.header(this, entry)
        }
        Box(Modifier.weight(1f)) {
            when {
                messages.isNotEmpty() -> MessageList(
                    messages, busy, vm::readMedia, agentName = extras.agentName, extra = extras.messageExtra,
                    actions = MessageActions(
                        onSpeak = extras.onSpeak ?: { t: String -> voice.read(t) },
                        onRegenerate = if (ready) vm::regenerate else null,
                        onEdit = if (ready) vm::editAndResend else null,
                        onSwitchToCpu = if (ready && entry != null && entry.id !in gpuFailed && vm.config(entry).accelerator != Accelerator.Cpu) vm::switchToCpuAndRetry else null,
                        modelName = entry?.displayName,
                    ),
                )
                !ready -> ModelGateStatus(vm.host, onOpenModels)
                else -> EmptyChat(
                    if (feature.taskId == com.bitlakelab.iagallery.tasks.TaskId.LLM_CHAT) "What would you like to ask?" else feature.emptyTitle,
                    feature.emptyBody, feature.starters.takeIf { supported } ?: emptyList(),
                    model = entry?.let { e -> modelLine(e, readiness as? ModelHost.Readiness.Ready) },
                ) { s ->
                    if (attachments.isEmpty() && (feature.requires == Capability.IMAGE || feature.requires == Capability.AUDIO)) text = s else send(s)
                }
            }
        }
        if (!ready && messages.isNotEmpty()) ModelStatusStrip(vm.host, onOpenModels)
        // the GPU failed under the model: it answers on the CPU until the app restarts
        if (ready && entry != null) gpuFailed[entry.id]?.let { why -> CpuNotice(entry.displayName, why) }
        voiceError?.let { e ->
            Banner(e, kind = BannerKind.Warning, action = "Dismiss", onAction = voice::clearError, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        Composer(
            text = text, onText = { text = it }, attachments = attachments,
            onAttach = { a ->
                // the models take one clip and a few images a turn
                if (a.kind == PendingAttachment.Kind.Audio) attachments.removeAll { it.kind == PendingAttachment.Kind.Audio }
                attachments.add(a)
            },
            onRemove = { attachments.remove(it) },
            busy = busy, enabled = ready && supported, onSend = { send(text) }, onStop = vm::stop,
            images = ready && images, audio = ready && audio,
            placeholder = when (readiness) {
                is ModelHost.Readiness.Ready -> feature.placeholder
                ModelHost.Readiness.NeedsDownload -> "Download the model to start"
                is ModelHost.Readiness.Preparing -> "Getting the model ready…"
                is ModelHost.Readiness.Failed -> "The model could not start"
                ModelHost.Readiness.NoModel -> "No model for this feature yet"
            },
            footnote = if (messages.isNotEmpty()) "Runs on this device. Answers can be wrong." else null,
            extraActions = {
                if (ready) {
                    com.bitlakelab.iagallery.ui.voice.DictateButton(enabled = supported && !busy) { t -> append(t) }
                    extras.composerActions(this, { send(it) }, { t -> append(t) })
                }
            },
        )
    }
}

@Composable
private fun CpuNotice(model: String, why: String) {
    var details by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
        Surface(
            onClick = { details = !details }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().testTag("cpu-notice"),
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.Memory, null, Modifier.size(16.dp).padding(top = 1.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Switched to the CPU: the GPU failed under $model. It stays on the CPU until the app restarts." +
                        if (details) " ($why)" else "",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = if (details) 8 else 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun modelLine(e: CatalogEntry, r: ModelHost.Readiness.Ready?): String =
    e.displayName + (r?.let { " · ready in ${seconds(it.initMs)} s · ${it.engine}" + (if (it.device.isNotEmpty()) " · ${it.device}" else "") } ?: "")

/** The empty conversation: a greeting, what the feature does, the model in use and suggestions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmptyChat(title: String, body: String, starters: List<String>, model: String? = null, onStarter: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp).testTag("empty-chat"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.widthIn(max = ConversationMaxWidth), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (model != null) {
                Spacer(Modifier.height(12.dp))
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text(
                        model, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag("model-in-use"), textAlign = TextAlign.Center,
                    )
                }
            }
            if (starters.isNotEmpty()) {
                Spacer(Modifier.height(28.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    starters.forEach { s ->
                        Surface(
                            onClick = { onStarter(s) }, shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.widthIn(max = 360.dp).testTag("starter"),
                        ) {
                            Text(s, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                        }
                    }
                }
            }
        }
    }
}
