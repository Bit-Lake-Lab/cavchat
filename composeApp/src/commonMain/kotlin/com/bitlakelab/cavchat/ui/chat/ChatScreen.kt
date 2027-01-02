package com.bitlakelab.cavchat.ui.chat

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
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Memory
import kotlinx.coroutines.launch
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
import com.bitlakelab.cavchat.platform.rememberClipboard
import com.bitlakelab.cavchat.platform.rememberTextSharer
import com.bitlakelab.cavchat.settings.Accelerator
import com.bitlakelab.cavchat.ui.models.ModelGateStatus
import com.bitlakelab.cavchat.ui.models.ModelStatusStrip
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
import com.bitlakelab.cavchat.feature.chat.MessageRole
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
import com.bitlakelab.cavchat.catalog.Capability
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.resources.report_answer_intro
import com.bitlakelab.cavchat.resources.report_answer_quote
import com.bitlakelab.cavchat.resources.report_answer_title
import com.bitlakelab.cavchat.ui.common.Banner
import com.bitlakelab.cavchat.ui.common.BannerKind
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.Shortcut
import com.bitlakelab.cavchat.ui.common.ShortcutHandler
import com.bitlakelab.cavchat.ui.models.ModelPickerButton
import com.bitlakelab.cavchat.ui.models.ModelPickerDialog
import org.jetbrains.compose.resources.stringResource

@Composable
fun ChatScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onManageSkills: () -> Unit = {},
) {
    val feature = vm.feature
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val selected by vm.host.selected.collectAsStateWithLifecycle()
    val readiness by vm.host.readiness.collectAsStateWithLifecycle()
    var showConfig by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    ShortcutHandler { k ->
        when (k) {
            Shortcut.NewChat -> { vm.newChat(); true }
            Shortcut.SearchChats -> false // the sidebar's search
            Shortcut.Stop -> if (busy) { vm.stop(); true } else false
        }
    }
    // the sidebar highlights the conversation on screen
    val sessions = org.koin.compose.koinInject<com.bitlakelab.cavchat.feature.chat.ConversationStore>().sessions
    androidx.compose.runtime.DisposableEffect(conversation.id) {
        sessions.shown(conversation.id)
        onDispose { sessions.shown(null) }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            GalleryTopBar(
                feature.title, onBack = onBack,
                titleContent = { ModelPickerButton(vm.host) { picker = true } },
                actions = {
                    vm.files?.let { FilesButton(it) }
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
            WithFilesPanel(vm, busy) {
                ChatBody(vm, selected, conversation.messages, busy, readiness, onOpenModels = { picker = true }, onManageSkills = onManageSkills)
            }
        }
    }
    val choosing by vm.choosing.collectAsStateWithLifecycle()
    if (choosing != null) {
        com.bitlakelab.cavchat.ui.models.ChooseModelDialog(vm.host, vm.lastUsedModel, onChoose = vm::chooseModel, onDismiss = vm::cancelChoosing)
    }
    if (picker) ModelPickerDialog(vm.host, onPick = vm::pickModel, onDismiss = { picker = false })
    val e = selected
    if (showConfig && e != null) {
        ConfigDialog(e, vm.config(e), onDismiss = { showConfig = false }, onSave = { vm.setConfig(e, it) }, showAccelerator = vm.picksDevice)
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

/** The chat's ⋮ menu: the model's settings, export, report a problem, delete. */
@Composable
private fun ChatMenu(hasModel: Boolean, hasMessages: Boolean, onSettings: () -> Unit, onExport: () -> String, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val copy = rememberClipboard()
    val share = rememberTextSharer()
    val touch = com.bitlakelab.cavchat.ui.common.touchFirst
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
            com.bitlakelab.cavchat.ui.support.ReportProblemMenuItem(screen = "chat", onOpened = { open = false }, tag = "chat-report-problem")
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
    onOpenModels: () -> Unit,
    onManageSkills: () -> Unit,
) {
    val feature = vm.feature
    var text by rememberSaveable { mutableStateOf("") }
    // skills: the ones this model can use; / and a name picks one for the message
    val noSkills = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.bitlakelab.cavchat.feature.agent.Skill>()) }
    val noneOff = remember { kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>()) }
    val allSkills by (vm.skills?.skills ?: noSkills).collectAsStateWithLifecycle()
    val skillsOff by (vm.skills?.disabled ?: noneOff).collectAsStateWithLifecycle()
    val picked by vm.pickedSkill.collectAsStateWithLifecycle()
    val usableSkills = remember(allSkills, skillsOff, entry) {
        if (entry == null) emptyList() else allSkills.filter { it.name !in skillsOff && vm.canUse(it, entry) }
    }
    val slash = text.takeIf { it.startsWith("/") && it.none { c -> c.isWhitespace() } }?.drop(1)
    val slashMatches = slash?.let { q -> usableSkills.filter { it.name.contains(q, ignoreCase = true) } }.orEmpty()
    fun pickSkill(s: com.bitlakelab.cavchat.feature.agent.Skill) { vm.pickSkill(s); text = "" }
    val attachments = remember { mutableStateListOf<PendingAttachment>() }
    val unsupported by vm.support.unsupported.collectAsStateWithLifecycle()
    val gpuFailed by vm.gpuFailed.collectAsStateWithLifecycle()
    val manager = org.koin.compose.koinInject<com.bitlakelab.cavchat.models.ModelManager>()
    val status by manager.status.collectAsStateWithLifecycle()
    fun can(capability: String) = entry != null && entry.has(capability) && capability !in unsupported[entry.id].orEmpty()
    val ready = readiness is ModelHost.Readiness.Ready && entry != null
    // an installed model takes a message before it is in memory: the message loads it
    val usable = ready || (
        entry != null && status[entry.id] is com.bitlakelab.cavchat.models.ModelStatus.Installed &&
            (readiness is ModelHost.Readiness.Idle || readiness is ModelHost.Readiness.Preparing || readiness is ModelHost.Readiness.Failed)
        )
    val idle = usable && readiness is ModelHost.Readiness.Idle
    val images = can(Capability.IMAGE)
    val audio = can(Capability.AUDIO)
    fun supported(a: PendingAttachment) = Attachments.supported(a, images, audio)
    // a draft's attachments the model does not take (after switching models) stay, greyed, and
    // are not sent
    val unsupportedDraft = attachments.filterNot(::supported)
    fun send(t: String) {
        vm.send(t, attachments.filter(::supported)); text = ""; attachments.clear()
    }
    fun append(t: String) { text = if (text.isBlank()) t else "$text $t"; vm.writing() }
    // a message whose model did not load comes back, before what was written meanwhile
    val returned by vm.returned.collectAsStateWithLifecycle()
    LaunchedEffect(returned) {
        vm.takeReturned()?.let { d ->
            text = listOf(d.text, text).filter { it.isNotBlank() }.joinToString("\n")
            attachments.addAll(0, d.attachments)
        }
    }
    val voice = org.koin.compose.koinInject<com.bitlakelab.cavchat.feature.voice.VoiceService>()
    val voiceError by voice.error.collectAsStateWithLifecycle()
    val settingsRepo = org.koin.compose.koinInject<com.bitlakelab.cavchat.settings.SettingsRepository>()
    val settings by settingsRepo.settings.collectAsStateWithLifecycle()
    val readAloud = settings.readAloud
    // read aloud: the platform's voice or a voice model on this device
    val canSpeak = remember(settings.ttsEngine, status) {
        if (settings.ttsEngine == com.bitlakelab.cavchat.feature.voice.VoiceService.SYSTEM) voice.systemTtsAvailable
        else manager.isInstalled(settings.ttsEngine)
    }
    val platform = org.koin.compose.koinInject<com.bitlakelab.cavchat.platform.Platform>()
    val videoFrames = org.koin.compose.koinInject<com.bitlakelab.cavchat.platform.VideoFrames>()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var working by remember { mutableStateOf<String?>(null) }
    var attachError by remember { mutableStateOf<String?>(null) }
    fun attachVideo(f: com.bitlakelab.cavchat.platform.PickedFile) {
        working = "Reading the video…"
        attachError = null
        scope.launch {
            try {
                val a = Attachments.video(
                    f, videoFrames, com.bitlakelab.cavchat.platform.Files.join(platform.dataDir, "tmp"), withSound = audio,
                    desktop = platform.os == com.bitlakelab.cavchat.platform.Os.Desktop,
                )
                attachments.add(a)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                attachError = (t as? Attachments.Failed)?.message ?: "\u201C${f.name}\u201D could not be read: ${t.message}"
            } finally {
                working = null
            }
        }
    }
    // Settings › Speech › Read answers aloud: an answer that just finished is read
    val launchDownload = org.koin.compose.koinInject<com.bitlakelab.cavchat.LaunchRequests>().autoDownload
    var wasBusy by remember { mutableStateOf(busy) }
    LaunchedEffect(busy) {
        if (wasBusy && !busy && readAloud) {
            messages.lastOrNull()?.takeIf { it.role == MessageRole.Assistant && it.text.isNotBlank() }?.let { voice.read(it.text, allowDownload = launchDownload) }
        }
        wasBusy = busy
    }
    // "Report this answer": the report form with the answer quoted; nothing goes until the user sends it
    val reportLauncher = org.koin.compose.koinInject<com.bitlakelab.cavchat.ui.support.ReportProblemLauncher>()
    val reportTitle = stringResource(Res.string.report_answer_title)
    val reportIntro = stringResource(Res.string.report_answer_intro)
    val reportQuote = stringResource(Res.string.report_answer_quote)
    val reportAnswer: ((String) -> Unit)? = if (reportLauncher.available) { text: String ->
        reportLauncher.open(
            com.bitlakelab.cavchat.support.AnswerReport.SCREEN,
            com.bitlakelab.cavchat.support.AnswerReport.prefill(text, reportTitle, reportIntro, reportQuote),
        )
    } else null
    Column(Modifier.fillMaxSize()) {
        if (ready && entry != null && !entry.runnable) {
            Banner("The catalog marks ${entry.displayName} as ${entry.status}: the runtime may not run it yet.", kind = BannerKind.Warning, modifier = Modifier.padding(12.dp))
        }
        Box(Modifier.weight(1f)) {
            when {
                messages.isNotEmpty() -> MessageList(
                    messages, busy, vm::readMedia,
                    actions = MessageActions(
                        onSpeak = if (canSpeak) { t: String -> voice.read(t) } else null,
                        onRegenerate = if (ready || idle) vm::regenerate else null,
                        onEdit = if (ready || idle) vm::editAndResend else null,
                        onSwitchToCpu = if (ready && entry != null && vm.picksDevice && entry.id !in gpuFailed && vm.config(entry).accelerator != Accelerator.Cpu) vm::switchToCpuAndRetry else null,
                        modelName = entry?.displayName,
                        onReport = reportAnswer,
                        files = vm.files?.let { rememberFileActions(it) },
                    ),
                )
                !ready && !idle -> ModelGateStatus(vm.host, onOpenModels)
                else -> EmptyChat(
                    feature.emptyTitle, feature.emptyBody, feature.starters,
                    model = entry?.let { e -> if (idle) "${e.displayName} · loads when you write" else modelLine(e, readiness as? ModelHost.Readiness.Ready) },
                ) { s -> send(s) }
            }
        }
        if (!ready && messages.isNotEmpty()) ModelStatusStrip(vm.host, onOpenModels, onCancel = { if (busy) vm.stop() else vm.host.cancel() })
        // the GPU failed under the model: it answers on the CPU until the app restarts
        if (ready && entry != null) gpuFailed[entry.id]?.let { why -> CpuNotice(entry.displayName, why) }
        voiceError?.let { e ->
            Banner(e, kind = BannerKind.Warning, action = "Dismiss", onAction = voice::clearError, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        attachError?.let { e ->
            Banner(e, kind = BannerKind.Warning, action = "Dismiss", onAction = { attachError = null }, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).testTag("attach-error"))
        }
        if (unsupportedDraft.isNotEmpty() && entry != null) {
            Banner(
                "${entry.displayName} does not take ${Attachments.describe(unsupportedDraft)}: the greyed attachments will not be sent. Remove them or pick another model.",
                kind = BannerKind.Warning, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).testTag("unsupported-attachments"),
            )
        }
        val config = entry?.let { e -> settings.modelConfigs[e.id] ?: vm.config(e) }
        Composer(
            text = text, onText = { text = it; if (it.isNotBlank()) vm.writing() }, attachments = attachments,
            onAttach = { a ->
                // the models take one clip a turn
                if (a.kind == PendingAttachment.Kind.Audio) attachments.removeAll { it.kind == PendingAttachment.Kind.Audio }
                attachError = null
                attachments.add(a)
            },
            onRemove = { attachments.remove(it) },
            busy = busy, enabled = usable,
            onSend = { if (slashMatches.isNotEmpty()) pickSkill(slashMatches.first()) else send(text) },
            onStop = vm::stop,
            // what the model takes, shown as soon as it is picked; usable once it is ready
            capabilities = ComposerCapabilities(images = images, video = images, audio = audio, files = entry != null),
            onPickVideo = ::attachVideo,
            onError = { attachError = it },
            isSupported = ::supported,
            working = working,
            placeholder = when (readiness) {
                ModelHost.Readiness.Idle, is ModelHost.Readiness.Ready -> feature.placeholder
                ModelHost.Readiness.NeedsDownload -> "Download the model to start"
                ModelHost.Readiness.NeedsReconvert -> "Convert the model again to start"
                is ModelHost.Readiness.Preparing -> "Getting the model ready…"
                is ModelHost.Readiness.Failed -> "The model could not start"
                ModelHost.Readiness.NoModel -> "No model for this feature yet"
            },
            footnote = if (messages.isNotEmpty()) "Runs on this device. Answers can be wrong." else null,
            extraActions = {
                if (entry != null && vm.skills != null && entry.has(Capability.TOOLS)) {
                    SkillsButton(usableSkills, enabled = usable && !busy, onPick = ::pickSkill, onManage = onManageSkills)
                }
                if (entry != null && config != null && entry.has(Capability.REASONING)) {
                    ThinkToggle(on = config.thinking, enabled = !busy) { vm.setConfig(entry, config.copy(thinking = it)) }
                }
            },
            header = picked?.let { s -> { PickedSkillChip(s) { vm.pickSkill(null) } } },
            above = if (usable && slashMatches.isNotEmpty()) { { SkillSuggestions(slashMatches, ::pickSkill) } } else null,
            trailingActions = {
                if (usable) com.bitlakelab.cavchat.ui.voice.DictateButton(enabled = !busy) { t -> append(t) }
            },
        )
    }
}

/** Thinking on or off for the model, when it can think before answering. */
@Composable
private fun ThinkToggle(on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val compact = com.bitlakelab.cavchat.ui.shell.LocalShell.current?.wide == false
    if (compact) {
        androidx.compose.material3.IconToggleButton(
            checked = on, onCheckedChange = onChange, enabled = enabled, modifier = Modifier.size(40.dp).testTag("think"),
            colors = androidx.compose.material3.IconButtonDefaults.iconToggleButtonColors(checkedContentColor = MaterialTheme.colorScheme.primary),
        ) { Icon(Icons.Outlined.Lightbulb, if (on) "Thinking on" else "Thinking off", Modifier.size(22.dp)) }
    } else {
        androidx.compose.material3.FilterChip(
            selected = on, onClick = { onChange(!on) }, enabled = enabled,
            label = { Text("Think") },
            leadingIcon = { Icon(Icons.Outlined.Lightbulb, null, Modifier.size(18.dp)) },
            modifier = Modifier.padding(horizontal = 4.dp).testTag("think"),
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

/**
 * "Gemma 4 E2B · ready in 3.4 s · cpu". The load time is left out when it is not known: a shared
 * runtime loads the model on the first message, so the app saw it ready at once. The device too:
 * the shared runtime does not say it.
 */
internal fun modelLine(e: CatalogEntry, r: ModelHost.Readiness.Ready?): String {
    if (r == null) return e.displayName
    val ms = r.loadMs.takeIf { it > 0 } ?: r.initMs
    return listOfNotNull(
        e.displayName,
        "ready in ${seconds(ms)} s".takeIf { ms >= 100 },
        r.device.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
}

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
