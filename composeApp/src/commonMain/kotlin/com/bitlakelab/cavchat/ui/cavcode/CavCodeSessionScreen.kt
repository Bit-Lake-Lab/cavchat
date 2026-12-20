package com.bitlakelab.cavchat.ui.cavcode

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.cavcode.api.AgentInfo
import com.bitlakelab.cavchat.cavcode.api.AssistantContent
import com.bitlakelab.cavchat.cavcode.api.FormField
import com.bitlakelab.cavchat.cavcode.api.FormInfo
import com.bitlakelab.cavchat.cavcode.api.InboxItem
import com.bitlakelab.cavchat.cavcode.api.Message
import com.bitlakelab.cavchat.cavcode.api.ModelInfo
import com.bitlakelab.cavchat.cavcode.api.PermissionRequest
import com.bitlakelab.cavchat.cavcode.api.toolSummary
import com.bitlakelab.cavchat.cavcode.remote.RemoteState
import com.bitlakelab.cavchat.ui.chat.Composer
import com.bitlakelab.cavchat.ui.chat.ConversationMaxWidth
import com.bitlakelab.cavchat.ui.chat.InfoMessage
import com.bitlakelab.cavchat.ui.chat.ThinkingSection
import com.bitlakelab.cavchat.ui.chat.TypingDots
import com.bitlakelab.cavchat.ui.chat.rememberFollowBottom
import com.bitlakelab.cavchat.ui.common.EmptyState
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.LongTextMore
import com.bitlakelab.cavchat.ui.common.rememberShownText
import com.bitlakelab.cavchat.ui.markdown.MarkdownView
import com.bitlakelab.cavchat.ui.theme.CodeStyle
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
fun CavCodeSessionScreen(vm: CavCodeSessionViewModel, onBack: () -> Unit, onSignIn: () -> Unit = onBack) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val host by vm.host.collectAsStateWithLifecycle()
    val view = ui.view
    val connected = connection is RemoteState.Connected
    val project = view.info?.location?.directory?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
    Scaffold(
        topBar = {
            GalleryTopBar(
                view.info?.title?.takeIf { it.isNotBlank() } ?: "New session",
                subtitle = if (connected) listOfNotNull(project, host?.name).joinToString(" · ") else statusLine(connection, null),
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            if (ui.missing) {
                EmptyState(Icons.Outlined.Terminal, "This session is not available", "It was deleted, or it belongs to a computer that is no longer online.") {
                    OutlinedButton(onClick = onBack) { Text("Back") }
                }
                return@Column
            }
            ConnectionBanner(connection, onRetry = vm::retry, onBack = onBack, onSignIn = onSignIn)
            ui.error?.let { ErrorLine(it, onDismiss = vm::dismissError) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (ui.loading && view.messages.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    Conversation(ui, onOlder = vm::loadOlder, onCancelQueued = vm::cancelQueued)
                }
            }
            // answers only reach CavCode over a live connection; the cards come back with it
            if (connected) Waiting(ui, onReply = vm::reply, onAnswer = vm::answer, onDismiss = vm::dismiss)
            val running = view.running
            Composer(
                text = ui.draft, onText = vm::setDraft,
                attachments = emptyList(), onAttach = {}, onRemove = {},
                // while CavCode works, an empty composer offers Stop; typing offers Send (delivered at its next step)
                busy = running && ui.draft.isBlank(),
                enabled = connected && view.info != null && !ui.sending,
                onSend = vm::send, onStop = vm::stop,
                capabilities = com.bitlakelab.cavchat.ui.chat.ComposerCapabilities(),
                placeholder = if (running) "Steer CavCode…" else "Ask CavCode…",
                extraActions = {
                    Pickers(ui.agents, view.info?.agent, ui.models, view.info?.model?.id, connected, vm::selectAgent, vm::selectModel)
                },
            )
        }
    }
}

@Composable
private fun Conversation(ui: CavCodeSessionViewModel.UiState, onOlder: () -> Unit, onCancelQueued: (String) -> Unit) {
    val view = ui.view
    val state = rememberLazyListState()
    val lastUser = view.messages.lastOrNull { it.type == "user" }?.id ?: view.inbox.lastOrNull()?.id
    val follow = rememberFollowBottom(state, lastUser)
    val lastAssistant = view.messages.lastOrNull { it.type == "assistant" }?.id
    // still working, and nothing of the answer shows yet
    val thinking = view.running && view.messages.lastOrNull()?.let { m -> m.type != "assistant" || m.content.isEmpty() } != false
    if (view.messages.isEmpty() && view.inbox.isEmpty() && !view.running) {
        EmptyState(Icons.Outlined.Terminal, "Ask CavCode", "It works in ${view.info?.location?.directory ?: "the project"} on your computer, with its local models.")
        return
    }
    LazyColumn(
        state = state, modifier = Modifier.fillMaxSize().nestedScroll(follow.connection).testTag("cavcode-messages"),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (view.older != null) {
            item(key = "older") {
                Centered {
                    TextButton(onClick = onOlder, enabled = !ui.loadingOlder, modifier = Modifier.fillMaxWidth()) {
                        Text(if (ui.loadingOlder) "Loading…" else "Show earlier messages")
                    }
                }
            }
        }
        items(view.messages, key = { it.id }) { m ->
            Centered { MessageItem(m, streaming = view.running && m.id == lastAssistant, live = view.running) }
        }
        items(view.inbox.filter { it.isPrompt || it.note != null }, key = { "inbox:" + it.id }) { q ->
            Centered { if (q.isPrompt) Queued(q, onCancel = { onCancelQueued(q.id) }) else InfoMessage(q.note.orEmpty()) }
        }
        if (thinking) item(key = "typing") { Centered { TypingDots() } }
    }
}

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().padding(horizontal = 16.dp), content = content)
    }
}

@Composable
private fun MessageItem(m: Message, streaming: Boolean, live: Boolean) {
    when (m.type) {
        "user" -> UserBubble(m.text.orEmpty())
        "assistant" -> Assistant(m, streaming, live)
        "idle" -> when (m.outcome) {
            "failed" -> ErrorBox(m.error?.message?.takeIf { it.isNotBlank() } ?: "CavCode stopped with an error.")
            "interrupted" -> InfoMessage("Stopped")
            else -> Unit
        }
        "agent-switched" -> InfoMessage("Agent: ${m.agent}")
        "model-switched" -> InfoMessage("Model: ${m.model?.id}")
        "skill" -> InfoMessage("Skill: ${m.name ?: m.text.orEmpty().take(40)}")
        "compaction" -> InfoMessage(
            when (m.status) {
                "running" -> "Summarizing the conversation…"
                "failed" -> "Couldn't summarize the conversation"
                else -> "Conversation summarized"
            },
        )
        "shell" -> {
            val failed = m.status != "running" && (m.status != "exited" || (m.exitCode ?: 0.0) != 0.0)
            ToolCard(
                name = "shell", summary = m.command,
                status = if (m.status == "running") "running" else if (failed) "error" else "completed",
                output = m.output?.output,
                error = when {
                    !failed -> null
                    m.status == "timeout" -> "Timed out"
                    m.status == "killed" -> "Stopped"
                    else -> m.exitLabel?.let { "Exited with $it" }
                },
                input = null, live = live,
            )
        }
        "synthetic", "system" -> m.description?.takeIf { it.isNotBlank() }?.let { InfoMessage(it) }
        else -> Unit
    }
}

@Composable
private fun UserBubble(text: String, footer: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().testTag("cavcode-user"), horizontalAlignment = Alignment.End) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = 560.dp)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                SelectionContainer { Text(rememberShownText(text), style = MaterialTheme.typography.bodyLarge) }
                LongTextMore(text, style = MaterialTheme.typography.bodyLarge)
            }
        }
        footer?.invoke()
    }
}

@Composable
private fun Queued(q: InboxItem, onCancel: () -> Unit) {
    UserBubble(q.payload.text) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Schedule, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(" Queued", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun Assistant(m: Message, streaming: Boolean, live: Boolean) {
    Column(Modifier.fillMaxWidth().testTag("cavcode-answer"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val lastText = m.content.indexOfLast { it.type == "text" }
        m.content.forEachIndexed { i, part ->
            when (part.type) {
                "reasoning" -> part.text?.takeIf { it.isNotBlank() }?.let { ThinkingSection(m.id + ":" + i, it) }
                "text" -> part.text?.takeIf { it.isNotEmpty() }?.let {
                    val shown = rememberShownText(it)
                    SelectionContainer {
                        MarkdownView(shown, Modifier.fillMaxWidth(), streaming = streaming && i == lastText && i == m.content.lastIndex && shown.length == it.length)
                    }
                    LongTextMore(it)
                }
                "tool" -> Tool(part, live)
            }
        }
        m.retry?.let { r ->
            Text(
                "Retrying (attempt ${r.attempt})${r.error?.message?.let { ": $it" } ?: ""}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        m.error?.message?.takeIf { it.isNotBlank() }?.let { ErrorBox(it) }
        if (m.finish == "length") Text("Reached the token limit", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tool(part: AssistantContent, live: Boolean) {
    val s = part.state
    val output = s?.content?.mapNotNull { it.text }?.joinToString("\n")?.takeIf { it.isNotBlank() }
    ToolCard(
        name = part.name ?: "tool",
        summary = toolSummary(part.name, s?.input),
        status = s?.status ?: "streaming",
        output = output,
        error = s?.error?.message,
        input = s?.input,
        live = live,
    )
}

/**
 * A tool call as a compact card: status, name, what it acted on, a few lines of its output.
 * A tool left open once the session stopped ([live] false) shows as stopped, not as still running.
 */
@Composable
private fun ToolCard(name: String, summary: String?, status: String, output: String?, error: String?, input: JsonElement?, live: Boolean) {
    var open by rememberSaveable(name + summary + status) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp), color = colors.surfaceContainer,
        border = BorderStroke(1.dp, if (status == "error") colors.error.copy(alpha = 0.5f) else colors.outlineVariant),
        onClick = { open = !open }, modifier = Modifier.fillMaxWidth().testTag("cavcode-tool"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (status) {
                    "completed" -> Icon(Icons.Outlined.CheckCircle, "Done", Modifier.size(16.dp), tint = colors.primary)
                    "error" -> Icon(Icons.Outlined.ErrorOutline, "Failed", Modifier.size(16.dp), tint = colors.error)
                    else -> if (!live) Icon(Icons.Outlined.StopCircle, "Stopped", Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                    else CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                }
                Spacer(Modifier.width(8.dp))
                Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                if (summary != null) {
                    Text(
                        summary, style = CodeStyle.copy(color = colors.onSurfaceVariant), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp).weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Hide details" else "Show details", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error, modifier = Modifier.padding(top = 4.dp), maxLines = if (open) Int.MAX_VALUE else 2) }
            val shown = output?.let { if (open) it.take(8_000) else it.lineSequence().take(3).joinToString("\n").take(400) }
            if (shown != null) {
                SelectionContainer {
                    Text(
                        shown, style = CodeStyle.copy(color = colors.onSurfaceVariant),
                        maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            AnimatedVisibility(open && input != null) {
                Text(prettyInput(input), style = CodeStyle.copy(color = colors.onSurfaceVariant), modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

private fun prettyInput(input: JsonElement?): String = when (input) {
    is JsonObject -> input.entries.joinToString("\n") { (k, v) -> "$k: ${(v as? JsonPrimitive)?.content ?: v.toString()}".take(600) }
    is JsonPrimitive -> input.content.take(2_000)
    null -> ""
    else -> input.toString().take(2_000)
}

@Composable
private fun ErrorBox(text: String) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp).padding(top = 2.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// What waits for the user: permission requests and questions
// ---------------------------------------------------------------------------------------------

@Composable
private fun Waiting(
    ui: CavCodeSessionViewModel.UiState,
    onReply: (PermissionRequest, String) -> Unit,
    onAnswer: (FormInfo, Map<String, Any>) -> Unit,
    onDismiss: (FormInfo) -> Unit,
) {
    val permissions = ui.view.permissions.filter { it.id !in ui.answering }
    val forms = ui.view.forms.filter { it.id !in ui.answering }
    if (permissions.isEmpty() && forms.isEmpty()) return
    Column(
        Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        permissions.forEach { PermissionCard(it, onReply) }
        forms.forEach { FormCard(it, onAnswer, onDismiss) }
    }
}

@Composable
private fun PermissionCard(r: PermissionRequest, onReply: (PermissionRequest, String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerHigh, border = BorderStroke(1.5.dp, colors.primary),
        modifier = Modifier.fillMaxWidth().testTag("cavcode-permission"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Shield, null, Modifier.size(20.dp), tint = colors.primary)
                Spacer(Modifier.width(8.dp))
                Text(permissionTitle(r.action), style = MaterialTheme.typography.titleSmall)
            }
            r.message?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (r.resources.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(8.dp), color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Text(
                            r.resources.take(6).joinToString("\n") + if (r.resources.size > 6) "\n… ${r.resources.size - 6} more" else "",
                            style = CodeStyle, modifier = Modifier.padding(10.dp), maxLines = 8, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            (r.metadata?.get("diff") as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { diff ->
                var open by remember { mutableStateOf(false) }
                TextButton(onClick = { open = !open }) { Text(if (open) "Hide the changes" else "Show the changes") }
                if (open) {
                    Surface(shape = RoundedCornerShape(8.dp), color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                        Text(diff.take(6_000), style = CodeStyle, modifier = Modifier.padding(10.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()))
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { onReply(r, "once") }, modifier = Modifier.testTag("cavcode-allow-once")) { Text("Allow once") }
                OutlinedButton(onClick = { onReply(r, "always") }, modifier = Modifier.testTag("cavcode-allow-always")) { Text("Always allow") }
                TextButton(
                    onClick = { onReply(r, "reject") }, modifier = Modifier.testTag("cavcode-reject"),
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                ) { Text("Reject") }
            }
        }
    }
}

private fun permissionTitle(action: String): String = when (action) {
    "edit" -> "CavCode wants to change files"
    "shell" -> "CavCode wants to run a command"
    "external_directory" -> "CavCode wants to use a folder outside the project"
    "subagent", "task" -> "CavCode wants to start a helper agent"
    "webfetch" -> "CavCode wants to open a web page"
    "read" -> "CavCode wants to read files"
    else -> "CavCode asks for permission: $action"
}

@Composable
private fun FormCard(f: FormInfo, onAnswer: (FormInfo, Map<String, Any>) -> Unit, onDismiss: (FormInfo) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val answers = remember(f.id) { mutableStateMapOf<String, Any>() }
    Surface(
        shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerHigh, border = BorderStroke(1.5.dp, colors.tertiary),
        modifier = Modifier.fillMaxWidth().testTag("cavcode-question"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.HelpOutline, null, Modifier.size(20.dp), tint = colors.tertiary)
                Spacer(Modifier.width(8.dp))
                Text(if (f.isQuestion) "CavCode has a question" else f.title.ifBlank { "CavCode needs some details" }, style = MaterialTheme.typography.titleSmall)
            }
            f.fields.forEach { field -> Field(field, answers) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val complete = f.fields.all { field -> answers[field.key].let { it != null && (it !is String || it.isNotBlank()) && (it !is List<*> || it.isNotEmpty()) } }
                Button(onClick = { onAnswer(f, answers.toMap()) }, enabled = complete, modifier = Modifier.testTag("cavcode-answer-send")) { Text("Answer") }
                TextButton(onClick = { onDismiss(f) }, modifier = Modifier.testTag("cavcode-answer-dismiss")) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun Field(field: FormField, answers: MutableMap<String, Any>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        field.title?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        field.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        val options = field.options.orEmpty()
        val multi = field.type == "multiselect"
        options.forEach { o ->
            val selected = if (multi) (answers[field.key] as? List<*>)?.contains(o.value) == true else answers[field.key] == o.value
            Row(
                Modifier.fillMaxWidth().clickable {
                    if (multi) {
                        val now = (answers[field.key] as? List<*>)?.map { it.toString() }.orEmpty()
                        answers[field.key] = if (o.value in now) now - o.value else now + o.value
                    } else {
                        answers[field.key] = o.value
                    }
                }.testTag("cavcode-option"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (multi) Checkbox(selected, onCheckedChange = null, modifier = Modifier.padding(8.dp)) else RadioButton(selected, onClick = null, modifier = Modifier.padding(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(o.label, style = MaterialTheme.typography.bodyMedium)
                    o.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        if (options.isEmpty() || field.custom) {
            var text by remember(field.key) { mutableStateOf("") }
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    if (it.isNotBlank()) answers[field.key] = if (multi) listOf(it) else it else if (options.isEmpty()) answers.remove(field.key)
                },
                placeholder = { Text(if (options.isEmpty()) "Your answer" else "Another answer") },
                modifier = Modifier.fillMaxWidth().testTag("cavcode-answer-text"),
                singleLine = false, maxLines = 4,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Agent and model pickers in the composer
// ---------------------------------------------------------------------------------------------

@Composable
private fun Pickers(
    agents: List<AgentInfo>,
    agent: String?,
    models: List<ModelInfo>,
    model: String?,
    enabled: Boolean,
    onAgent: (AgentInfo) -> Unit,
    onModel: (ModelInfo) -> Unit,
) {
    Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (agents.isNotEmpty()) {
            Picker(
                label = agents.firstOrNull { it.id == agent }?.name ?: agent ?: agents.first().name,
                items = agents.map { it.name to it.description }, enabled = enabled, tag = "cavcode-agent",
            ) { i -> onAgent(agents[i]) }
        }
        if (models.isNotEmpty()) {
            Picker(
                label = models.firstOrNull { it.id == model }?.name ?: model ?: "Model",
                items = models.map { it.name to it.family }, enabled = enabled, tag = "cavcode-model",
            ) { i -> onModel(models[i]) }
        }
    }
}

@Composable
private fun Picker(label: String, items: List<Pair<String, String?>>, enabled: Boolean, tag: String, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.testTag(tag)) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
            Icon(Icons.Outlined.ArrowDropDown, null, Modifier.size(18.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            items.forEachIndexed { i, (name, detail) ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(name)
                            detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
                        }
                    },
                    onClick = { open = false; onPick(i) },
                )
            }
        }
    }
}
