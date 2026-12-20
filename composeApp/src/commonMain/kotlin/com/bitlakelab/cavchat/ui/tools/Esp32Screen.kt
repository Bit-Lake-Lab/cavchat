package com.bitlakelab.cavchat.ui.tools

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.tools.esp32.BoardLook
import com.bitlakelab.cavchat.tools.esp32.CatalogModel
import com.bitlakelab.cavchat.tools.esp32.Esp32Problem
import com.bitlakelab.cavchat.tools.esp32.Esp32State
import com.bitlakelab.cavchat.tools.esp32.Esp32Step
import com.bitlakelab.cavchat.tools.esp32.Esp32Task
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.HostOs
import com.bitlakelab.cavchat.tools.esp32.SystemState
import com.bitlakelab.cavchat.tools.esp32.WifiMode
import com.bitlakelab.cavchat.tools.esp32.WifiNetwork
import com.bitlakelab.cavchat.ui.common.Banner
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.centeredContent
import com.bitlakelab.cavchat.ui.theme.CodeStyle

/**
 * Tools › ESP32: the board drawn as it is on the left, four steps on the right (connect, install
 * the system, add a model, try it), one button at a time. Narrow windows stack them.
 */
@Composable
fun Esp32Screen(wizard: Esp32Wizard, onBack: () -> Unit) {
    val s by wizard.state.collectAsStateWithLifecycle()
    // ports are looked at only while the screen is shown
    DisposableEffect(wizard) {
        wizard.show()
        onDispose { wizard.hide() }
    }
    var confirmErase by remember { mutableStateOf(false) }
    Scaffold(topBar = { GalleryTopBar("ESP32 board", subtitle = "A tiny model on a microcontroller", onBack = onBack) }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            if (maxWidth >= 840.dp) {
                Row(Modifier.centeredContent(1160.dp).fillMaxHeight().padding(horizontal = 24.dp)) {
                    Column(
                        Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        BoardView(s, Modifier.fillMaxWidth().height(340.dp))
                        Details(s, wizard, onErase = { confirmErase = true })
                    }
                    Spacer(Modifier.width(28.dp))
                    Column(Modifier.weight(0.58f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp)) {
                        Steps(s, wizard)
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    BoardView(s, Modifier.fillMaxWidth().height(230.dp))
                    Steps(s, wizard)
                    Details(s, wizard, onErase = { confirmErase = true })
                }
            }
        }
    }
    if (s.wifi != null) WifiDialog(s, wizard)
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("Erase the models?") },
            text = { Text("Every model on the board is deleted. CavChat's system and the Wi-Fi settings stay.") },
            confirmButton = {
                TextButton(
                    onClick = { confirmErase = false; wizard.eraseModels() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("esp32-erase-confirm"),
                ) { Text("Erase") }
            },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text("Cancel") } },
        )
    }
}

// ---- the board, drawn ----------------------------------------------------------------------

@Composable
private fun BoardView(s: Esp32State, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Esp32BoardArt(s.look, modifier.testTag("esp32-board-${s.look.name.lowercase()}"))
        val (title, line) = caption(s)
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 4.dp))
        Text(line, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun caption(s: Esp32State): Pair<String, String> {
    val task = s.task
    return when {
        s.look == BoardLook.Unplugged -> "No board yet" to "Plug your ESP32 into a USB port."
        task is Esp32Task.Probing -> "Board found" to "Looking at it…"
        task is Esp32Task.Flashing -> (if (task.update) "Updating the system" else "Installing the system") to flashPhase(task)
        task is Esp32Task.Installing -> "Adding ${task.model.name}" to installPhase(task)
        task == Esp32Task.LoadingModels -> "Connected" to "Reading its models…"
        task == Esp32Task.Writing -> "Writing" to (s.runningModel?.name ?: "The model") + " is writing a story."
        task is Esp32Task.Wifi -> "Wi-Fi" to task.label + "…"
        task is Esp32Task.Other -> task.label + "…" to "One moment."
        s.problem != null -> s.problem.title to "See what to do on the right."
        s.step == Esp32Step.Try -> "Ready" to ((s.runningModel?.name ?: s.status?.model?.name ?: "A model") + " runs on it.")
        s.step == Esp32Step.System && s.systemState == SystemState.Older -> "Connected" to "Its system is older than this app's."
        s.step == Esp32Step.System -> "Connected" to "It doesn't run CavChat's system yet."
        else -> "Connected" to "It has no model yet."
    }
}

private fun flashPhase(t: Esp32Task.Flashing): String = when (t.phase) {
    "connect" -> "Talking to the board…"
    "erase" -> "Erasing the board…"
    "write" -> "Writing the system · ${percent(t.fraction)}"
    "verify" -> "Checking what was written…"
    "boot" -> "Starting it (the first start takes up to a minute)…"
    else -> "Working…"
}

private fun installPhase(t: Esp32Task.Installing): String = when (t.phase) {
    "erase" -> "Making room…"
    "plan" -> "Seeing what the board lacks…"
    "send" -> "Sending it · ${percent(t.fraction)}"
    "switch" -> "Switching to it…"
    "boot" -> "Starting it…"
    else -> "Working…"
}

private fun percent(f: Float?): String = f?.let { "${(it * 100).toInt()} %" } ?: "…"

// ---- the steps -----------------------------------------------------------------------------

@Composable
private fun Steps(s: Esp32State, w: Esp32Wizard) {
    val step = s.step
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.animateContentSize()) {
        StepCard(1, "Connect the board", Esp32Step.Connect, step, connectSummary(s)) { ConnectStep(s, w) }
        StepCard(2, if (s.systemState == SystemState.Older) "Update the system" else "Install the system", Esp32Step.System, step, systemSummary(s)) { SystemStep(s, w) }
        StepCard(3, "Add a model", Esp32Step.Model, step, modelSummary(s)) { ModelStep(s, w) }
        StepCard(4, "Try it", Esp32Step.Try, step, null) { TryStep(s, w) }
    }
}

private fun connectSummary(s: Esp32State): String? {
    val b = s.board ?: return null
    val chip = Esp32Wizard.chipName(b.chip).removePrefix("an ").removePrefix("a ")
    return listOfNotNull(chip + (b.revision?.let { " rev $it" } ?: ""), b.flashSize?.let { formatBytes(it) + " flash" }, s.port).joinToString(" · ")
}

private fun systemSummary(s: Esp32State): String? = s.system?.let { "CavChat system ${it.firmware}" }

private fun modelSummary(s: Esp32State): String? =
    if (s.status?.model == null) null else (s.runningModel?.name ?: s.status.model.name ?: "A model") + " runs on it"

@Composable
private fun StepCard(number: Int, title: String, me: Esp32Step, current: Esp32Step, summary: String?, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    val done = me.ordinal < current.ordinal
    val active = me == current
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (active) c.surfaceContainerLow else c.surface,
        border = BorderStroke(1.dp, if (active) c.primary.copy(alpha = 0.5f) else c.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("esp32-step-${me.name.lowercase()}"),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = if (active) 18.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(30.dp).background(
                        when {
                            done -> c.primary
                            active -> c.primaryContainer
                            else -> c.surfaceContainerHighest
                        },
                        CircleShape,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) {
                        Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = c.onPrimary)
                    } else {
                        Text(
                            "$number", style = MaterialTheme.typography.labelLarge,
                            color = if (active) c.onPrimaryContainer else c.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = if (active) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                        color = if (active || done) c.onSurface else c.onSurfaceVariant,
                    )
                    if (done && summary != null) {
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (active) {
                Spacer(Modifier.height(14.dp))
                content()
            }
        }
    }
}

@Composable
private fun ConnectStep(s: Esp32State, w: Esp32Wizard) {
    val c = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val problem = s.problem
        when {
            s.port == null -> {
                if (problem?.code == "unplugged") Banner("${problem.title}. ${problem.hint}")
                else if (problem != null) ProblemCard(problem, null)
                Text("Plug your ESP32 into this computer with a USB cable that carries data (some cables only charge).", style = MaterialTheme.typography.bodyLarge)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("esp32-looking")) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Looking for it…", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
                // USB ports only: a computer has serial ports of its own (Bluetooth, a debug console)
                val usb = s.ports.filter { it.usb != null || it.likely }
                if (usb.isNotEmpty()) {
                    Text("Is it one of these?", style = MaterialTheme.typography.titleSmall)
                    usb.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Usb, null, tint = c.onSurfaceVariant)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (p.label != p.port) Text(p.port, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = { w.choosePort(p.port) }) { Text("Use it") }
                        }
                    }
                }
                Text(connectHint(s.host), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            problem != null -> ProblemCard(problem, onRetry = w::retry)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Looking at the board… A new board takes about 15 seconds.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun connectHint(host: HostOs) = when (host) {
    HostOs.Windows -> "Doesn't show up? Windows may need the USB driver for the board's USB chip: CP210x (Silicon Labs) or CH340 (WCH)."
    HostOs.Linux -> "Doesn't show up, or CavChat may not open it? Your user must be in the dialout group (uucp on Arch)."
    HostOs.Mac -> "Doesn't show up? Try another cable or another USB port."
}

@Composable
private fun SystemStep(s: Esp32State, w: Esp32Wizard) {
    val c = MaterialTheme.colorScheme
    val task = s.task
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            task is Esp32Task.Flashing -> {
                Progress(flashPhase(task), task.fraction, active = true)
                Text("Keep the board plugged in until it's done.", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                OutlinedButton(onClick = w::cancel, modifier = Modifier.testTag("esp32-cancel")) { Text("Cancel") }
            }
            s.problem != null -> ProblemCard(s.problem, onRetry = {
                w.dismissProblem()
                w.installSystem()
            })
            s.systemState == SystemState.Older -> {
                Text(
                    "The board has version ${s.system?.firmware}; this app brings ${s.firmware}. Updating keeps its models and its Wi-Fi.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = w::installSystem, enabled = !s.busy, modifier = Modifier.testTag("esp32-install-system")) { Text("Update the system") }
            }
            else -> {
                Text(
                    "This board doesn't run CavChat's system yet. Installing it takes about a minute and erases everything on the board.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = w::installSystem, enabled = !s.busy, modifier = Modifier.testTag("esp32-install-system")) { Text("Install the system") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelStep(s: Esp32State, w: Esp32Wizard) {
    val c = MaterialTheme.colorScheme
    val task = s.task
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val catalog = s.catalog
        when {
            task is Esp32Task.Installing -> {
                Progress(installPhase(task), task.fraction, active = true)
                val parts = if (task.tensorsTotal != null && task.tensorsDone != null) "${task.tensorsDone} of ${task.tensorsTotal} parts" else null
                val bytes = if (task.total > 0) "${formatBytes(task.done)} of ${formatBytes(task.total)}" else null
                listOfNotNull(parts, bytes).takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
                Text("If it stops, the next try goes on from where it was.", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                OutlinedButton(onClick = w::cancel, modifier = Modifier.testTag("esp32-cancel")) { Text("Cancel") }
            }
            s.problem != null -> ProblemCard(s.problem, onRetry = w::retry)
            catalog == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Reading the board's models…", style = MaterialTheme.typography.bodyMedium)
            }
            else -> {
                Text("Pick a model. They come with CavChat: nothing is downloaded.", style = MaterialTheme.typography.bodyLarge)
                catalog.forEach { m -> ModelCard(m, selected = s.selected == m.id, running = s.runningId == m.id, onSelect = { w.select(m.id) }) }
                val pick = catalog.firstOrNull { it.id == s.selected }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val label = when {
                        pick == null -> "Add to the board"
                        pick.update -> "Update it"
                        pick.installed && s.runningId == pick.id -> "Keep it"
                        pick.installed -> "Use it"
                        else -> "Add to the board"
                    }
                    Button(
                        onClick = w::installModel,
                        enabled = pick != null && pick.fits && !s.busy,
                        modifier = Modifier.testTag("esp32-install-model"),
                    ) { Text(label) }
                    val current = s.runningModel
                    if (s.changingModel && current != null) {
                        TextButton(onClick = { w.changeModel(false) }) { Text("Keep ${current.name}") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(m: CatalogModel, selected: Boolean, running: Boolean, onSelect: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) c.primaryContainer.copy(alpha = 0.45f) else c.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.primary else c.outlineVariant),
        modifier = Modifier.fillMaxWidth()
            .selectable(selected = selected, enabled = m.fits, role = Role.RadioButton, onClick = onSelect)
            .testTag("esp32-model-${m.id}"),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            RadioButton(selected = selected, onClick = null, enabled = m.fits)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(m.name, style = MaterialTheme.typography.titleMedium)
                m.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    languageName(m.language)?.let { Chip(it) }
                    m.bytes?.let { Chip(formatBytes(it)) }
                    m.context?.let { Chip("$it-token context") }
                    when {
                        running -> Chip("Running", strong = true)
                        m.update -> Chip("Update ready", strong = true)
                        m.installed -> Chip("On the board")
                    }
                    if (!m.fits) Chip("Doesn't fit this board")
                }
            }
        }
    }
}

private fun languageName(code: String?): String? = when (code?.lowercase()) {
    null, "" -> null
    "en" -> "English"
    "es" -> "Spanish"
    "fr" -> "French"
    "de" -> "German"
    "pt" -> "Portuguese"
    "it" -> "Italian"
    else -> code
}

@Composable
private fun Chip(text: String, strong: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = if (strong) c.primary else c.surfaceContainerHighest) {
        Text(
            text, style = MaterialTheme.typography.labelMedium, color = if (strong) c.onPrimary else c.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun TryStep(s: Esp32State, w: Esp32Wizard) {
    val c = MaterialTheme.colorScheme
    val model = s.runningModel
    var prompt by remember(model?.id) { mutableStateOf(model?.samplePrompt ?: "Once upon a time") }
    val story = s.story
    val writing = s.task == Esp32Task.Writing
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Banner("These tiny models don't answer questions: they go on from what you write, like the start of a story.")
        if (s.problem != null) ProblemCard(s.problem, onRetry = w::retry)
        OutlinedTextField(
            prompt, { prompt = it },
            label = { Text("Start of the story") },
            singleLine = true,
            enabled = !writing,
            modifier = Modifier.fillMaxWidth().testTag("esp32-prompt"),
        )
        if (story != null) {
            Surface(shape = MaterialTheme.shapes.medium, color = c.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().testTag("esp32-story")) {
                SelectionContainer(Modifier.heightIn(min = 96.dp, max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        buildAnnotatedString {
                            // the board sends what follows the prompt: the prompt, then the story
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(story.prompt) }
                            append(story.text)
                            if (story.running) withStyle(SpanStyle(color = c.primary)) { append(" ▍") }
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            story.stats?.let { st ->
                val parts = listOfNotNull(
                    st.tokens?.let { if (it == 1) "1 token" else "$it tokens" },
                    st.tokensPerSecond?.takeIf { it > 0 }?.let { "${(it * 10).toInt() / 10.0} tokens/s" },
                    st.context?.let { "context $it" },
                    // how it ended: stopped, or the model's own end (`length` is just the most it writes)
                    when {
                        st.stopped -> "stopped"
                        st.finish == "stop" -> "the end"
                        else -> null
                    },
                )
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, modifier = Modifier.testTag("esp32-stats"))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (writing) {
                Button(onClick = w::stopStory, modifier = Modifier.testTag("esp32-stop")) { Text("Stop") }
            } else {
                Button(onClick = { w.ask(prompt) }, enabled = prompt.isNotBlank() && !s.busy, modifier = Modifier.testTag("esp32-write")) {
                    Text(if (story == null) "Write" else "Write again")
                }
            }
            TextButton(onClick = { w.changeModel() }, enabled = !s.busy) { Text("Use another model") }
        }
    }
}

@Composable
private fun Progress(label: String, fraction: Float?, active: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("esp32-progress")) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        if (fraction != null) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
        else if (active) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

/** What went wrong and what to do, with the tool's own words behind "Show details". */
@Composable
private fun ProblemCard(p: Esp32Problem, onRetry: (() -> Unit)?) {
    val c = MaterialTheme.colorScheme
    var details by remember(p) { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.medium, color = c.errorContainer.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth().testTag("esp32-problem")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.ErrorOutline, null, tint = c.error)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, style = MaterialTheme.typography.titleMedium)
                    Text(p.hint, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (!p.details.isNullOrBlank()) {
                TextButton(onClick = { details = !details }) { Text(if (details) "Hide details" else "Show details") }
                if (details) {
                    Surface(shape = MaterialTheme.shapes.small, color = c.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                        SelectionContainer(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                            Text(p.details, style = CodeStyle, modifier = Modifier.padding(12.dp))
                        }
                    }
                }
            }
            if (onRetry != null) Button(onClick = onRetry, modifier = Modifier.testTag("esp32-retry")) { Text("Try again") }
        }
    }
}

// ---- what the board says about itself ------------------------------------------------------

@Composable
private fun Details(s: Esp32State, w: Esp32Wizard, onErase: () -> Unit) {
    val b = s.board ?: return
    val c = MaterialTheme.colorScheme
    val st = s.status
    val system = s.system
    Surface(
        shape = MaterialTheme.shapes.large, color = c.surfaceContainerLow, border = BorderStroke(1.dp, c.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("esp32-details"),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("The board", style = MaterialTheme.typography.titleMedium)
            Fact("Chip", listOfNotNull(Esp32Wizard.chipName(b.chip).removePrefix("an ").removePrefix("a ") + (b.revision?.let { " rev $it" } ?: ""), b.flashSize?.let { formatBytes(it) + " flash" }).joinToString(" · "))
            Fact("System", system?.let { "CavChat ${it.firmware}" } ?: "None")
            if (system != null) {
                Fact("Model", st?.model?.let { m -> (s.runningModel?.name ?: m.name ?: "A model") + (m.bytes?.let { " · ${formatBytes(it)}" } ?: "") } ?: "None")
                val heap = st?.heapFree
                if (heap != null) Fact("Memory", "${formatBytes(heap)} free" + (st.heapTotal?.let { " of ${formatBytes(it)}" } ?: ""))
                st?.storeFree?.let { Fact("Model store", "${formatBytes(it)} free") }
                st?.wifi?.let { wifi ->
                    val text = when {
                        wifi.onNetwork -> "On ${wifi.ssid} · ${wifi.ip}" +
                            (if (wifi.apOn == true && wifi.apSsid != null) ", and its own network ${wifi.apSsid}" else "")
                        // saved but not joined: out of range, or its password changed
                        wifi.trying -> "Trying to join ${wifi.ssid}" +
                            (if (wifi.apOn == true && wifi.apSsid != null) ". Its own network, ${wifi.apSsid}, is on" else "")
                        wifi.apOn == true && wifi.apSsid != null -> "Its own network, ${wifi.apSsid}" + (wifi.ip?.let { " · $it" } ?: "")
                        else -> "Off"
                    }
                    Fact("Wi-Fi", text)
                    if (wifi.apOn == true) wifi.apPassword?.let { Secret("Password", it) }
                }
            }
            if (system != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                FlowRowActions(s, w, onErase)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowActions(s: Esp32State, w: Esp32Wizard, onErase: () -> Unit) {
    val ok = s.system != null && !s.busy && s.port != null
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = w::openWifi, enabled = ok, modifier = Modifier.testTag("esp32-wifi")) {
            Icon(Icons.Outlined.Wifi, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Wi-Fi")
        }
        TextButton(onClick = w::restart, enabled = ok, modifier = Modifier.testTag("esp32-restart")) { Text("Restart") }
        TextButton(
            onClick = onErase, enabled = ok && s.status?.model != null,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag("esp32-erase"),
        ) { Text("Erase models") }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 110.dp).width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** A password shown as dots until asked. */
@Composable
private fun Secret(label: String, value: String) {
    var shown by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(if (shown) value else "•".repeat(10), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("esp32-ap-password"))
        }
        IconButton(onClick = { shown = !shown }, modifier = Modifier.size(32.dp).testTag("esp32-ap-password-reveal")) {
            Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (shown) "Hide the password" else "Show the password", Modifier.size(18.dp))
        }
    }
}

// ---- Wi-Fi ---------------------------------------------------------------------------------

@Composable
private fun WifiDialog(s: Esp32State, w: Esp32Wizard) {
    val sheet = s.wifi ?: return
    val c = MaterialTheme.colorScheme
    val wifi = s.status?.wifi
    // a network's name, or OTHER for one typed by hand
    var chosen by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    fun choose(ssid: String) {
        chosen = ssid.takeIf { it != chosen }
        password = ""
        reveal = false
    }
    // what opens under a chosen network (its password, Join) can open below the sheet's edge
    val chosenFields = remember { BringIntoViewRequester() }
    LaunchedEffect(chosen) {
        if (chosen != null) {
            // once they are laid out
            withFrameNanos { }
            chosenFields.bringIntoView()
        }
    }
    Dialog(onDismissRequest = w::closeWifi) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = c.surfaceContainerHigh, modifier = Modifier.widthIn(max = 460.dp).testTag("esp32-wifi-sheet")) {
            Column(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Wi-Fi", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "On your Wi-Fi, phones and computers on it can reach the board. " +
                        when {
                            wifi?.onNetwork == true -> "It's on ${wifi.ssid} now."
                            wifi?.trying == true -> "It's trying to join ${wifi.ssid}" + (if (wifi.apOn == true) ", with its own network on meanwhile." else ".")
                            wifi?.apOn == true -> "It's on its own network now."
                            else -> "Its Wi-Fi is off now."
                        },
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                )
                // at the top: after a join the sheet is back at its start, where this is seen
                sheet.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error, modifier = Modifier.testTag("esp32-wifi-error")) }
                val joining = sheet.joining
                if (joining != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Joining $joining… the board restarts to join it.", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Networks nearby", style = MaterialTheme.typography.titleSmall)
                            Text("The board only uses 2.4 GHz networks.", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        }
                        IconButton(onClick = w::scanWifi, enabled = !s.busy) { Icon(Icons.Outlined.Refresh, "Look again") }
                    }
                    if (sheet.scanning) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        // two passes, about 4 s; with its own network alone the board restarts it to look
                        Text(
                            if (wifi?.mode == WifiMode.Own) "Looking takes a few seconds and restarts its own network: phones on it join again."
                            else "Looking takes a few seconds.",
                            style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                        )
                    }
                    sheet.networks?.let { list ->
                        if (list.isEmpty()) Text("No networks found.", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                        list.forEach { n ->
                            NetworkRow(n, missed = n.ssid in sheet.missed, selected = chosen == n.ssid, onClick = { choose(n.ssid) })
                            if (chosen == n.ssid) {
                                Column(Modifier.padding(start = 36.dp).bringIntoViewRequester(chosenFields), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (n.secure) WifiPassword(password, { password = it }, reveal, { reveal = !reveal })
                                    Button(
                                        onClick = { w.joinWifi(n.ssid, password) },
                                        enabled = !s.busy && (!n.secure || password.isNotEmpty()),
                                        modifier = Modifier.testTag("esp32-wifi-join"),
                                    ) { Text("Join ${n.ssid}") }
                                }
                            }
                        }
                    }
                    // a hidden network, or one the looks keep missing
                    OtherNetworkRow(selected = chosen == OTHER, onClick = { choose(OTHER) })
                    if (chosen == OTHER) {
                        Column(Modifier.padding(start = 36.dp).bringIntoViewRequester(chosenFields), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                name, { name = it.replace("\n", "") },
                                label = { Text("Network name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("esp32-wifi-name"),
                            )
                            WifiPassword(password, { password = it }, reveal, { reveal = !reveal }, label = "Password (none for an open network)")
                            Button(
                                onClick = { w.joinWifi(name.trim(), password) },
                                enabled = !s.busy && name.isNotBlank(),
                                modifier = Modifier.testTag("esp32-wifi-join"),
                            ) { Text(if (name.isBlank()) "Join" else "Join ${name.trim()}") }
                        }
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Its own network", style = MaterialTheme.typography.bodyLarge)
                        wifi?.apSsid?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
                    }
                    Switch(checked = wifi?.apOn == true, onCheckedChange = { w.accessPoint(it) }, enabled = !s.busy)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (wifi?.mode?.hasNetwork == true && wifi.ssid != null) {
                        TextButton(onClick = w::forgetWifi, enabled = !s.busy) { Text("Forget ${wifi.ssid}") }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = w::closeWifi, modifier = Modifier.testTag("esp32-wifi-close")) { Text("Done") }
                }
            }
        }
    }
}

/** What the "Other network…" choice stands for in the sheet's `chosen`: no network has a blank name. */
private const val OTHER = ""

@Composable
private fun WifiPassword(password: String, onChange: (String) -> Unit, reveal: Boolean, onReveal: () -> Unit, label: String = "Password") {
    OutlinedTextField(
        password, onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = onReveal) {
                Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "Hide the password" else "Show the password")
            }
        },
        modifier = Modifier.fillMaxWidth().testTag("esp32-wifi-password"),
    )
}

@Composable
private fun OtherNetworkRow(selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) c.secondaryContainer else c.surfaceContainerHigh, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
            .testTag("esp32-network-other"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Add, null, tint = c.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Other network…", style = MaterialTheme.typography.bodyLarge)
            Text("Type its name: a hidden network, or one not found", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
    }
}

@Composable
private fun NetworkRow(n: WifiNetwork, missed: Boolean, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) c.secondaryContainer else c.surfaceContainerHigh, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
            .testTag("esp32-network-${n.ssid}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Wifi, null, tint = if (missed) c.onSurfaceVariant else signalColor(n.rssi, c.primary, c.onSurfaceVariant), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(n.ssid, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        // a network the last look missed is still listed: scans miss networks now and then
        if (missed) Text("Not seen just now", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        else n.rssi?.let { Text(signal(it), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
        if (n.secure) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Outlined.Lock, "Needs a password", Modifier.size(16.dp), tint = c.onSurfaceVariant)
        }
    }
}

private fun signal(rssi: Int) = when {
    rssi >= -55 -> "Strong"
    rssi >= -70 -> "Good"
    else -> "Weak"
}

private fun signalColor(rssi: Int?, strong: androidx.compose.ui.graphics.Color, weak: androidx.compose.ui.graphics.Color) =
    if ((rssi ?: -100) >= -70) strong else weak
