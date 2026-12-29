package com.bitlakelab.cavchat.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.feature.chat.ChatMessageRecord
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.feature.chat.MessageStats
import com.bitlakelab.cavchat.feature.chat.ToolCallRecord
import com.bitlakelab.cavchat.platform.rememberClipboard
import com.bitlakelab.cavchat.platform.rememberTextSharer
import com.bitlakelab.cavchat.ui.common.EnterSendTextField
import com.bitlakelab.cavchat.ui.common.LongTextMore
import com.bitlakelab.cavchat.ui.common.rememberShownText
import com.bitlakelab.cavchat.ui.common.touchFirst
import com.bitlakelab.cavchat.feature.workspace.WorkspacePrompts
import com.bitlakelab.cavchat.ui.markdown.LocalBlockActions
import com.bitlakelab.cavchat.ui.markdown.MarkdownView
import com.bitlakelab.cavchat.ui.theme.CodeStyle
import kotlinx.coroutines.launch
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.resources.report_answer_action
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

/** What the user can do with the messages; null hides the action. */
class MessageActions(
    val onSpeak: ((String) -> Unit)? = null,
    /** Answer the last user message again. */
    val onRegenerate: (() -> Unit)? = null,
    /** Edit a user message and send it again: (message id, new text). */
    val onEdit: ((String, String) -> Unit)? = null,
    /** After an error: load the model on the CPU and answer again. */
    val onSwitchToCpu: (() -> Unit)? = null,
    /** The model's display name, for the stats. */
    val modelName: String? = null,
    /** "Report this answer": opens the report form with the answer's text, for the user to send or not. */
    val onReport: ((String) -> Unit)? = null,
    /** The files of the answers; null where there are none. */
    val files: FileActions? = null,
)

/**
 * The conversation: a centred column (at most [ConversationMaxWidth]) with the user's messages as
 * bubbles on the right and the answers as full-width Markdown; tool calls and results as compact
 * expandable rows; actions under each answer. Streaming follows the bottom only while the user is
 * there ([rememberFollowBottom]).
 */
@Composable
fun MessageList(
    messages: List<ChatMessageRecord>,
    busy: Boolean,
    readMedia: (String) -> ByteArray?,
    modifier: Modifier = Modifier,
    agentName: String = "Model",
    onSpeak: ((String) -> Unit)? = null,
    extra: @Composable (ChatMessageRecord) -> Unit = {},
    actions: MessageActions = MessageActions(onSpeak = onSpeak),
) {
    val state = rememberLazyListState()
    val follow = rememberFollowBottom(state, messages)
    val last = messages.lastOrNull()
    val lastUserId = messages.lastOrNull { it.role == MessageRole.User }?.id
    val lastAnswerId = messages.lastOrNull { it.role == MessageRole.Assistant }?.id
    val scope = rememberCoroutineScope()
    val touch = touchFirst
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = state, modifier = Modifier.fillMaxSize().nestedScroll(follow.connection).testTag("messages"),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            itemsIndexed(messages, key = { _, m -> m.id }) { _, m ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().padding(horizontal = 16.dp)) {
                        when (m.role) {
                            MessageRole.User -> UserMessage(m, readMedia, editable = !busy && m.id == lastUserId, touch, actions.onEdit)
                            MessageRole.Assistant -> AssistantMessage(
                                m, streaming = busy && m.id == last?.id, isLastAnswer = m.id == lastAnswerId && !busy,
                                actions, touch, extra,
                            )
                            MessageRole.Tool ->
                                if (actions.files != null && m.outputs.isNotEmpty()) FileToolMessage(m, actions.files) else ToolMessage(m, readMedia)
                            MessageRole.Info -> InfoMessage(m.text)
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = !follow.following && state.canScrollForward,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        ) {
            SmallFloatingActionButton(
                onClick = { follow.following = true; scope.launch { state.scrollToEnd() } },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("scroll-to-bottom"),
            ) { Icon(Icons.Outlined.KeyboardArrowDown, "Scroll to the bottom") }
        }
    }
}

@Composable
private fun UserMessage(
    m: ChatMessageRecord,
    readMedia: (String) -> ByteArray?,
    editable: Boolean,
    touch: Boolean,
    onEdit: ((String, String) -> Unit)?,
) {
    var editing by rememberSaveable(m.id) { mutableStateOf(false) }
    var draft by rememberSaveable(m.id) { mutableStateOf(m.text) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val copy = rememberClipboard()
    Column(Modifier.fillMaxWidth().hoverable(interaction).testTag("user-message"), horizontalAlignment = Alignment.End) {
        if (m.images.isNotEmpty()) {
            Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                m.images.forEach { p ->
                    val bmp = remember(p) { readMedia(p)?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() } }
                    if (bmp != null) {
                        Image(bmp, "Attached image", contentScale = ContentScale.Crop, modifier = Modifier.size(168.dp).clip(RoundedCornerShape(14.dp)))
                    }
                }
            }
        }
        m.audio.forEach { p -> AudioClip(p, readMedia) }
        if (m.videos.isNotEmpty() || m.files.isNotEmpty() || m.skill != null) {
            Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                m.skill?.let { SkillTag(it) }
                m.videos.forEach { v -> VideoThumb(v, readMedia) }
                m.files.forEach { f -> FileChip(f.name) }
            }
        }
        if (editing && onEdit != null) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    EnterSendTextField(
                        draft, { draft = it }, onSend = { editing = false; onEdit(m.id, draft) }, canSend = draft.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("edit-input"), maxLines = 10,
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        OutlinedButton(onClick = { editing = false; draft = m.text }) { Text("Cancel") }
                        Button(onClick = { editing = false; onEdit(m.id, draft) }, enabled = draft.isNotBlank(), modifier = Modifier.testTag("edit-send")) { Text("Send") }
                    }
                }
            }
        } else if (m.text.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.widthIn(max = 560.dp),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    SelectionContainer { Text(rememberShownText(m.text), style = MaterialTheme.typography.bodyLarge) }
                    LongTextMore(m.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
            // copy and edit: under the last message on touch screens, on hover elsewhere
            val show = hovered || (touch && editable)
            Row(Modifier.height(32.dp).alpha(if (show) 1f else 0f)) {
                ActionIcon(Icons.Outlined.ContentCopy, "Copy", enabled = show) { copy(m.text) }
                if (editable && onEdit != null) ActionIcon(Icons.Outlined.Edit, "Edit", enabled = show, tag = "edit") { draft = m.text; editing = true }
            }
        }
    }
}

/** A video sent in a message: its first still, its length and how many stills the model saw. */
@Composable
private fun VideoThumb(v: com.bitlakelab.cavchat.feature.chat.VideoRecord, readMedia: (String) -> ByteArray?) {
    val bmp = remember(v) { v.frames.firstOrNull()?.let(readMedia)?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() } }
    Box(Modifier.size(width = 200.dp, height = 132.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).testTag("message-video")) {
        if (bmp != null) Image(bmp, "Video: ${v.name}", contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        Surface(
            shape = RoundedCornerShape(8.dp), color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f),
            contentColor = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
        ) {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Movie, null, Modifier.size(14.dp))
                val secs = (v.durationMs + 500) / 1000
                Text(
                    " " + (if (secs > 0) "${secs / 60}:${(secs % 60).toString().padStart(2, '0')} · " else "") +
                        "${v.frames.size} stills" + if (v.audio != null) " · sound" else "",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/** The skill the user picked for the message. */
@Composable
private fun SkillTag(name: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.testTag("message-skill")) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.Extension, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

/** A text file sent in a message. */
@Composable
private fun FileChip(name: String) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.testTag("message-file")) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Description, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                Text("Text file", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AudioClip(path: String, readMedia: (String) -> ByteArray?) {
    val player = com.bitlakelab.cavchat.media.rememberAudioPlayer()
    val playing by player.playing.collectAsStateWithLifecycle()
    val bytes = remember(path) { readMedia(path) }
    val seconds = remember(bytes) { bytes?.let { com.bitlakelab.cavchat.media.Wav.info(it)?.durationMs }?.let { it / 1000.0 } }
    Surface(
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.padding(bottom = 6.dp),
    ) {
        Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (playing) player.stop() else bytes?.let(player::play) }, enabled = bytes != null) {
                Icon(if (playing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, if (playing) "Stop" else "Play")
            }
            Icon(Icons.Outlined.GraphicEq, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(6.dp))
            Text("Audio clip" + (seconds?.let { " · ${oneDecimal(it)} s" } ?: ""), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantMessage(
    m: ChatMessageRecord,
    streaming: Boolean,
    isLastAnswer: Boolean,
    actions: MessageActions,
    touch: Boolean,
    extra: @Composable (ChatMessageRecord) -> Unit,
) {
    val copy = rememberClipboard()
    val share = rememberTextSharer()
    Column(Modifier.fillMaxWidth().testTag("answer"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        m.reasoning?.takeIf { it.isNotBlank() }?.let { ThinkingSection(m.id, it) }
        when {
            m.text.isEmpty() && streaming && m.toolCalls.isEmpty() -> TypingDots()
            m.text.isNotEmpty() && actions.files != null && (m.outputs.isNotEmpty() || (streaming && actions.files.writing)) ->
                AnswerWithFiles(m, streaming, actions.files)
            m.text.isNotEmpty() -> {
                val shown = rememberShownText(m.text)
                CompositionLocalProvider(LocalBlockActions provides actions.files?.blocks.takeIf { !streaming }) {
                    SelectionContainer { MarkdownView(shown, Modifier.fillMaxWidth(), streaming = streaming && shown.length == m.text.length) }
                }
                LongTextMore(m.text)
            }
        }
        // a tool that works on a file says so in its result, with the file
        val calls = m.toolCalls.filterNot { c -> actions.files != null && WorkspacePrompts.tools.any { it.name == c.name } }
        if (calls.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                calls.forEach { ToolCallChip(it) }
            }
        }
        m.error?.let { e ->
            ErrorPanel(
                e,
                onRetry = actions.onRegenerate.takeIf { isLastAnswer },
                onSwitchToCpu = actions.onSwitchToCpu.takeIf { isLastAnswer && mayBeTheGpu(e) },
            )
        }
        if (m.finishReason == "cancelled") Muted("Stopped")
        if (m.finishReason == "length") Muted("Reached the token limit")
        extra(m)
        // a step that only called tools has nothing to copy: its actions wait for the answer
        if (!streaming && (m.text.isNotEmpty() || (m.stats != null && m.toolCalls.isEmpty()))) {
            Row(Modifier.padding(top = 0.dp).offset(x = (-8).dp), verticalAlignment = Alignment.CenterVertically) {
                var copied by remember { mutableStateOf(false) }
                LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
                ActionIcon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy, if (copied) "Copied" else "Copy") { copy(m.text); copied = true }
                if (isLastAnswer && actions.onRegenerate != null) ActionIcon(Icons.Outlined.Refresh, "Regenerate", tag = "regenerate") { actions.onRegenerate.invoke() }
                if (actions.onSpeak != null && m.text.isNotBlank()) ActionIcon(Icons.AutoMirrored.Outlined.VolumeUp, "Read aloud") { actions.onSpeak.invoke(m.text) }
                if (touch && m.text.isNotBlank()) ActionIcon(Icons.Outlined.Share, "Share") { share(m.text) }
                if (actions.onReport != null && m.text.isNotBlank()) {
                    ActionIcon(Icons.Outlined.Flag, stringResource(Res.string.report_answer_action), tag = "report-answer") { actions.onReport.invoke(m.text) }
                }
                m.stats?.let { StatsButton(it, actions.modelName) }
            }
        }
    }
}

@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, tag: String? = null, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(34.dp).let { if (tag != null) it.testTag(tag) else it }) {
        Icon(icon, label, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ThinkingSection(id: String, thoughts: String) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    Column {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 4.dp, horizontal = 2.dp).testTag("thinking"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Lightbulb, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text("Thinking", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Hide thinking" else "Show thinking", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(open) {
            Row(Modifier.height(IntrinsicSize.Min).padding(top = 4.dp, start = 6.dp)) {
                Box(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                Column(Modifier.padding(start = 12.dp)) {
                    SelectionContainer {
                        Text(rememberShownText(thoughts), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    LongTextMore(thoughts)
                }
            }
        }
    }
}

@Composable
private fun ToolCallChip(call: ToolCallRecord) {
    var open by rememberSaveable(call.id + call.name) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = { open = !open }, modifier = Modifier.testTag("tool-call"),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Build, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text(call.name, style = MaterialTheme.typography.labelLarge)
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) {
                Text(call.argumentsJson, style = CodeStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant), modifier = Modifier.padding(top = 4.dp).widthIn(max = 520.dp))
            }
        }
    }
}

/**
 * Whether an answer's error may be the GPU's (the runtime's internal error, or a message naming
 * the GPU, as the model manager tells them apart): only then is the CPU worth a try. A model that
 * is missing or a request the runtime refuses would fail there too.
 */
internal fun mayBeTheGpu(error: String): Boolean = "MESH-E-INTERNAL" in error || "GPU" in error

@Composable
private fun ErrorPanel(message: String, onRetry: (() -> Unit)?, onSwitchToCpu: (() -> Unit)?) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().testTag("answer-error")) {
        Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Row {
                Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp).padding(top = 2.dp))
                Spacer(Modifier.width(10.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (onRetry != null || onSwitchToCpu != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (onSwitchToCpu != null) {
                        TextButton(onClick = onSwitchToCpu, modifier = Modifier.testTag("switch-cpu")) {
                            Icon(Icons.Outlined.Memory, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Switch to CPU")
                        }
                    }
                    if (onRetry != null) {
                        TextButton(onClick = onRetry, modifier = Modifier.testTag("retry")) {
                            Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Retry")
                        }
                    }
                }
            }
        }
    }
}

/** The stats of an answer in a small popover: speed, time to first token, tokens, model, device. */
@Composable
private fun StatsButton(s: MessageStats, model: String?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(34.dp).testTag("stats-toggle")) {
            Icon(Icons.Outlined.Info, "Stats", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(
                    if (s.decodeTps > 0) "${oneDecimal(s.decodeTps)} tokens/s" else "${seconds(s.latencyMs)} s",
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp),
                )
                StatsTable(s, model)
            }
        }
    }
}

@Composable
fun StatsCard(s: MessageStats, model: String? = null) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.testTag("stats"),
    ) {
        Column(Modifier.padding(12.dp)) { StatsTable(s, model) }
    }
}

@Composable
private fun StatsTable(s: MessageStats, model: String?) {
    Column(Modifier.testTag("stats"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        StatRow("Time to first token", "${seconds(s.ttftMs)} s")
        StatRow("Prefill speed", "${oneDecimal(s.prefillTps)} tokens/s")
        // too short an answer to time (or one that came at once): no speed rather than a wrong one
        if (s.decodeTps > 0) StatRow("Decode speed", "${oneDecimal(s.decodeTps)} tokens/s")
        StatRow("Latency", "${seconds(s.latencyMs)} s")
        StatRow("Tokens", "${s.promptTokens} in · ${s.completionTokens} out" + if (s.reusedTokens > 0) " · ${s.reusedTokens} reused" else "")
        if (s.imageMs > 0) StatRow("Image encoding", "${seconds(s.imageMs)} s")
        if (s.audioMs > 0) StatRow("Audio encoding", "${seconds(s.audioMs)} s")
        if (s.loadMs > 0) StatRow("Load", "${seconds(s.loadMs)} s")
        if (model != null) StatRow("Model", model)
        if (s.device.isNotEmpty()) StatRow("Device", s.device)
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.widthIn(min = 260.dp, max = 360.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(Modifier.size(12.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ToolMessage(m: ChatMessageRecord, readMedia: (String) -> ByteArray?) {
    val card = m.card
    val actions = org.koin.compose.koinInject<com.bitlakelab.cavchat.platform.PlatformActions>()
    var raw by rememberSaveable(m.id) { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("tool-result"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable { raw = !raw }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Build, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(card?.title ?: "Tool · ${m.toolName ?: "result"}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
                Icon(if (raw) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (raw) "Hide details" else "Show details", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            card?.text?.takeIf { it.isNotBlank() }?.let {
                Text(it.take(600), style = MaterialTheme.typography.bodyMedium)
            }
            card?.imagePath?.let { path ->
                val bmp = remember(path) { readMedia(path)?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() } }
                if (bmp != null) Image(bmp, card.title, modifier = Modifier.size(220.dp).clip(RoundedCornerShape(10.dp)))
            }
            card?.url?.let { url ->
                if (com.bitlakelab.cavchat.platform.inlineWebViews) {
                    com.bitlakelab.cavchat.platform.WebPage(url, Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(10.dp)), iframe = card.iframe)
                }
            }
            val open = card?.openUrl ?: card?.url?.takeIf { !com.bitlakelab.cavchat.platform.inlineWebViews }
            if (open != null) {
                TextButton(onClick = { actions.openUrl(open) }) { Text(if (open.startsWith("file:")) "Open the page" else "Open") }
            }
            if (raw || card == null) {
                Text(m.text.take(800), style = CodeStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
            }
        }
    }
}

@Composable
fun InfoMessage(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Three dots that pulse while the first token is on its way. */
@Composable
internal fun TypingDots() {
    val t = rememberInfiniteTransition()
    Row(Modifier.height(28.dp).testTag("typing"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            val a by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(600, delayMillis = i * 150), RepeatMode.Reverse))
            Box(Modifier.size(7.dp).alpha(a).background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
        }
    }
}

/** Whether a chat list keeps its newest line in view, and what stops it. */
@Stable
class FollowBottom {
    /** True while the list sticks to its end; the user scrolling back stops it, reaching the end again resumes it. */
    var following by mutableStateOf(true)

    /** Notices the user's own scrolling (finger, wheel, fling), not the list's programmatic scrolls. */
    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y > 0f) following = false // the list moved towards older messages
            return Offset.Zero
        }
    }
}

/**
 * Standard chat scrolling: while [FollowBottom.following], the list is kept at its end as the
 * answer grows, without animation (a jump per token would fight the layout); when the user scrolls
 * up it stays where they put it; a new message from the user follows again.
 */
@Composable
fun rememberFollowBottom(state: LazyListState, messages: List<ChatMessageRecord>): FollowBottom =
    rememberFollowBottom(state, lastUserId = messages.lastOrNull { it.role == MessageRole.User }?.id)

/** [rememberFollowBottom] for any list: [lastUserId] is the newest message the user sent. */
@Composable
fun rememberFollowBottom(state: LazyListState, lastUserId: Any?): FollowBottom {
    val follow = remember { FollowBottom() }
    // a message the user just sent brings the list back to the end
    LaunchedEffect(lastUserId) {
        if (lastUserId != null) { follow.following = true; state.scrollToEnd() }
    }
    LaunchedEffect(state) {
        // grew past the end while following: go to the new end (once per change, no animation)
        launch {
            snapshotFlow { follow.following && state.canScrollForward }
                .collect { behind -> if (behind && !state.isScrollInProgress) state.scrollToEnd { follow.following && !state.isScrollInProgress } }
        }
        // the user scrolled back to the end: follow again
        launch {
            snapshotFlow { state.canScrollForward }.collect { more -> if (!more) follow.following = true }
        }
    }
    return follow
}

/**
 * Puts the end of the last item at the bottom of the viewport, at the next frame: a change seen
 * during a layout pass (the list grew) must not scroll inside that pass, which throws
 * "performMeasureAndLayout called during measure layout" and stops the screen's effects.
 * [stillWanted] is asked again after waiting.
 */
suspend fun LazyListState.scrollToEnd(stillWanted: () -> Boolean = { true }) {
    androidx.compose.runtime.withFrameNanos { }
    if (!stillWanted()) return
    val n = layoutInfo.totalItemsCount
    if (n == 0) return
    // an offset past the item's end: the list stops at its real end
    scrollToItem(n - 1, scrollOffset = Int.MAX_VALUE / 4)
}

fun seconds(ms: Long): String = oneDecimal(ms / 1000.0, 2)

fun oneDecimal(v: Double, places: Int = 1): String {
    var f = 1.0
    repeat(places) { f *= 10 }
    val r = kotlin.math.round(v * f) / f
    val s = r.toString()
    val dot = s.indexOf('.')
    return if (dot < 0) s + "." + "0".repeat(places) else s + "0".repeat((places - (s.length - dot - 1)).coerceAtLeast(0))
}
