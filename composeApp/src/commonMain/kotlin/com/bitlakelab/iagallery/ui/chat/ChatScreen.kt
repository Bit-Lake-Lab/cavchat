package com.bitlakelab.iagallery.ui.chat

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
import androidx.compose.material3.OutlinedCard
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
import com.bitlakelab.iagallery.ui.models.ModelGate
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
    Scaffold(
        topBar = {
            GalleryTopBar(
                feature.title, onBack = onBack,
                below = if (home) null else ({ ModelSelectorChip(vm.host, compact = true) }),
                titleContent = if (home) ({ ModelSelectorChip(vm.host) }) else null,
                actions = {
                    IconButton(onClick = vm::newChat, modifier = Modifier.testTag("chat-new")) { Icon(Icons.Outlined.AddComment, "New chat") }
                    IconButton(onClick = { showConfig = true }, enabled = selected != null) { Icon(Icons.Outlined.Tune, "Model settings") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            ModelGate(vm.host, onOpenModels) { entry ->
                ChatBody(vm, entry, conversation.messages, busy, readiness, extras)
            }
        }
    }
    val e = selected
    if (showConfig && e != null) {
        ConfigDialog(e, vm.config(e), onDismiss = { showConfig = false }, onSave = { vm.setConfig(e, it) })
    }
}

@Composable
private fun ChatBody(
    vm: ChatViewModel,
    entry: CatalogEntry,
    messages: List<ChatMessageRecord>,
    busy: Boolean,
    readiness: ModelHost.Readiness,
    extras: ChatExtras,
) {
    val feature = vm.feature
    var text by rememberSaveable { mutableStateOf("") }
    val attachments = remember { mutableStateListOf<PendingAttachment>() }
    val unsupported by vm.support.unsupported.collectAsStateWithLifecycle()
    val gpuFailed by vm.gpuFailed.collectAsStateWithLifecycle()
    fun can(capability: String) = entry.has(capability) && capability !in unsupported[entry.id].orEmpty()
    val supported = feature.requires == null || can(feature.requires)
    val images = feature.images && can(Capability.IMAGE)
    val audio = feature.audio && can(Capability.AUDIO)
    fun send(t: String) {
        vm.send(t, attachments.toList()); text = ""; attachments.clear()
    }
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
        gpuFailed[entry.id]?.let { why ->
            Banner(
                "The GPU failed under ${entry.displayName}, so it runs on the CPU until the app restarts. ($why)",
                kind = BannerKind.Warning, modifier = Modifier.padding(12.dp),
            )
        }
        (readiness as? ModelHost.Readiness.Ready)?.let { r ->
            Text(
                "${entry.displayName} ready in ${seconds(r.initMs)} s · ${r.engine}" + (if (r.device.isNotEmpty()) " · ${r.device}" else ""),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp), textAlign = TextAlign.Center,
            )
        }
        extras.header(this, entry)
        Box(Modifier.weight(1f)) {
            if (messages.isEmpty()) {
                EmptyChat(feature.emptyTitle, feature.emptyBody, feature.starters.takeIf { supported } ?: emptyList()) { s ->
                    if (attachments.isEmpty() && (feature.requires == Capability.IMAGE || feature.requires == Capability.AUDIO)) text = s else send(s)
                }
            } else {
                MessageList(messages, busy, vm::readMedia, agentName = extras.agentName, onSpeak = extras.onSpeak ?: { t: String -> voice.read(t) }, extra = extras.messageExtra)
            }
        }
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
            busy = busy, enabled = supported, onSend = { send(text) }, onStop = vm::stop,
            images = images, audio = audio, placeholder = feature.placeholder,
            extraActions = {
                com.bitlakelab.iagallery.ui.voice.DictateButton(enabled = supported && !busy) { t -> text = if (text.isBlank()) t else "$text $t" }
                extras.composerActions(this, { send(it) }, { t -> text = if (text.isBlank()) t else "$text $t" })
            },
        )
    }
}

@Composable
fun EmptyChat(title: String, body: String, starters: List<String>, onStarter: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        starters.forEach { s ->
            OutlinedCard(onClick = { onStarter(s) }, modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                Text(s, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
