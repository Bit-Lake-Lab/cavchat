package com.bitlakelab.cavchat.ui.tools

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.platform.rememberClipboard
import com.bitlakelab.cavchat.tools.converter.ConvertPhase
import com.bitlakelab.cavchat.tools.converter.ConverterStage
import com.bitlakelab.cavchat.tools.converter.ConverterState
import com.bitlakelab.cavchat.tools.converter.ModelConverter
import com.bitlakelab.cavchat.tools.converter.ModelFormat
import com.bitlakelab.cavchat.tools.converter.ModelSource
import com.bitlakelab.cavchat.tools.converter.Precisions
import com.bitlakelab.cavchat.tools.converter.TokenizerNeed
import com.bitlakelab.cavchat.ui.common.Banner
import com.bitlakelab.cavchat.ui.common.BannerKind
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.centeredContent
import com.bitlakelab.cavchat.ui.theme.CodeStyle
import kotlinx.coroutines.delay

/** Tools › Model converter: pick a model, choose how, convert, and see where it went. */
@Composable
fun ConverterScreen(converter: ModelConverter, onBack: () -> Unit) {
    val s by converter.state.collectAsStateWithLifecycle()
    Scaffold(topBar = { GalleryTopBar("Model converter", subtitle = "Any model, made a CAVS DB model", onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Column(
                Modifier.centeredContent(720.dp).padding(horizontal = 24.dp, vertical = 12.dp).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (s.stage) {
                    ConverterStage.Pick, ConverterStage.Inspecting -> DropZone(converter, inspecting = s.stage == ConverterStage.Inspecting)
                    ConverterStage.Options -> {
                        s.source?.let { SourceCard(it, onChange = converter::startOver) }
                        if (s.source?.problem == null) Options(s, converter)
                    }
                    ConverterStage.Converting -> {
                        s.source?.let { SourceCard(it, onChange = null) }
                        ProgressCard(s, onCancel = converter::cancel)
                    }
                    ConverterStage.Done -> ResultCard(s, converter)
                    ConverterStage.Failed -> {
                        s.source?.let { SourceCard(it, onChange = null) }
                        ErrorCard(s, onRetry = converter::backToOptions, onOther = converter::startOver)
                    }
                }
            }
        }
    }
}

@Composable
private fun DropZone(converter: ModelConverter, inspecting: Boolean) {
    val c = MaterialTheme.colorScheme
    var hover by remember { mutableStateOf(false) }
    val edge = if (hover) c.primary else c.outline
    Box(
        Modifier.fillMaxWidth().heightIn(min = 300.dp)
            .then(converter.dropTarget { hover = it })
            .background(if (hover) c.primaryContainer.copy(alpha = 0.5f) else c.surfaceContainerLow, RoundedCornerShape(20.dp))
            .drawBehind {
                drawRoundRect(
                    edge, cornerRadius = CornerRadius(20.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 10.dp.toPx()))),
                )
            }
            .padding(28.dp)
            .testTag("converter-drop"),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (inspecting) {
                CircularProgressIndicator()
                Text("Looking at it…", style = MaterialTheme.typography.titleMedium)
                return@Column
            }
            Box(Modifier.size(72.dp).background(c.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.UploadFile, null, Modifier.size(36.dp), tint = c.onPrimaryContainer)
            }
            Text("Drop a model here", style = MaterialTheme.typography.headlineSmall)
            Text(
                "A Hugging Face or MLX folder, a GGUF file, a PyTorch model folder, a nanoGPT ckpt.pt or a llama2.c .bin.",
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { converter.choose(folder = true) }, modifier = Modifier.testTag("converter-choose-folder")) {
                    Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Choose a folder")
                }
                TextButton(onClick = { converter.choose(folder = false) }, modifier = Modifier.testTag("converter-choose-file")) { Text("or a file") }
            }
        }
    }
}

/** What was picked: its format as a badge, its name, and what a quick look found. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceCard(source: ModelSource, onChange: (() -> Unit)?) {
    val c = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = c.surfaceContainerLow, border = BorderStroke(1.dp, c.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("converter-source")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FormatBadge(source.format)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(source.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        source.path, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.StartEllipsis,
                    )
                }
                if (onChange != null) TextButton(onClick = onChange, modifier = Modifier.testTag("converter-change")) { Text("Change") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                source.format?.let { Fact(it.label) }
                if (source.bytes > 0) Fact(formatBytes(source.bytes))
                source.architecture?.let { Fact(it) }
                source.precision?.let { Fact(it) }
            }
            source.problem?.let { Banner(it, kind = BannerKind.Warning) }
        }
    }
}

@Composable
private fun Fact(text: String) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
    }
}

@Composable
private fun FormatBadge(format: ModelFormat?) {
    val c = MaterialTheme.colorScheme
    val (label, bg, fg) = when (format) {
        ModelFormat.HuggingFace -> Triple("HF", c.primaryContainer, c.onPrimaryContainer)
        ModelFormat.Mlx -> Triple("MLX", c.tertiaryContainer, c.onTertiaryContainer)
        ModelFormat.Gguf -> Triple("GGUF", c.primary, c.onPrimary)
        ModelFormat.PyTorch -> Triple("PT", c.tertiary, c.onTertiary)
        ModelFormat.NanoGpt -> Triple("nano", c.secondaryContainer, c.onSecondaryContainer)
        ModelFormat.Llama2c -> Triple(".bin", c.secondaryContainer, c.onSecondaryContainer)
        null -> Triple("?", c.errorContainer, c.onErrorContainer)
    }
    Box(Modifier.size(52.dp).background(bg, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = fg)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Options(s: ConverterState, converter: ModelConverter) {
    val c = MaterialTheme.colorScheme
    val source = s.source ?: return
    var advanced by remember(source.path) { mutableStateOf(s.type !in Precisions.presets.map { it.type }) }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("Name")
            OutlinedTextField(
                s.name, converter::setName, singleLine = true, isError = s.nameError != null,
                supportingText = { Text(s.nameError ?: "What it's called in the repository") },
                modifier = Modifier.fillMaxWidth().testTag("converter-name"),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Size and quality")
            Precisions.presets.forEach { p ->
                val selected = s.type == p.type
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (selected) c.primaryContainer.copy(alpha = 0.45f) else c.surface,
                    border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.primary else c.outlineVariant),
                    modifier = Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { converter.setType(p.type) }.testTag("converter-type-${p.type}"),
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected, onClick = null, modifier = Modifier.padding(horizontal = 8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.title, style = MaterialTheme.typography.titleSmall)
                            Text(p.detail, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        }
                    }
                }
            }
            TextButton(onClick = { advanced = !advanced }, modifier = Modifier.testTag("converter-more-types")) {
                Text(if (advanced) "Fewer types" else "More types")
                Icon(if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
            }
            if (advanced) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Precisions.all.forEach { t -> FilterChip(s.type == t, onClick = { converter.setType(t) }, label = { Text(t) }) }
                }
            }
        }
        if (source.tokenizer == TokenizerNeed.Required) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("Tokenizer")
                PathRow(
                    s.tokenizer ?: "Not chosen yet", action = "Choose…", onAction = converter::chooseTokenizer,
                    muted = s.tokenizer == null, tag = "converter-tokenizer",
                )
                Text(
                    "This checkpoint has no tokenizer of its own: pick ${source.tokenizerHint ?: "its tokenizer"}.",
                    style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("Save to")
            PathRow(s.destination, action = "Change", onAction = converter::chooseDestination, tag = "converter-destination")
            val repo = s.repository.ifEmpty { s.destination }
            Text(
                if (repo != s.destination) "That folder has other files, so it goes in a new folder inside it: ${repo.substringAfterLast('/').substringAfterLast('\\')}."
                else "A CAVS DB repository: converted models are kept together here.",
                style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
            )
        }
        Button(
            onClick = converter::convert, enabled = s.canConvert,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("converter-convert"),
        ) { Text("Convert", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun PathRow(path: String, action: String, onAction: () -> Unit, tag: String, muted: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.medium, color = c.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.FolderOpen, null, Modifier.size(20.dp), tint = c.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text(
                path, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                color = if (muted) c.onSurfaceVariant else c.onSurface, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAction, modifier = Modifier.testTag(tag)) { Text(action) }
        }
    }
}

/** Seconds as `0:07`, `12:30`, `1:02:03`. */
internal fun clock(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    val h = t / 3600
    val m = (t % 3600) / 60
    val sec = t % 60
    val ss = sec.toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$ss" else "$m:$ss"
}

/** How long it took, from a second up: `3 s`, `2:05`. */
internal fun took(ms: Long): String? = when {
    ms < 1_000 -> null
    ms < 60_000 -> "${ms / 1000} s"
    else -> clock(ms)
}

@Composable
private fun rememberNow(running: Boolean): Long {
    var now by remember { mutableLongStateOf(kotlin.time.Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(running) {
        while (running) {
            now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            delay(500)
        }
    }
    return now
}

@Composable
private fun ProgressCard(s: ConverterState, onCancel: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val now = rememberNow(true)
    val phase = s.phase ?: ConvertPhase.Reading
    Surface(shape = MaterialTheme.shapes.large, color = c.surfaceContainerLow, border = BorderStroke(1.dp, c.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("converter-progress")) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(phase.label + "…", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                s.fraction?.let { Text("${(it * 100).toInt()}%", style = MaterialTheme.typography.headlineSmall, color = c.primary) }
            }
            val f = s.fraction
            if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(10.dp))
            else LinearProgressIndicator(Modifier.fillMaxWidth().height(10.dp))
            PhaseSteps(phase)
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Text("Elapsed ${clock(now - s.startedAtMs)}", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                s.outputBytes?.let { Text("Size after ${formatBytes(it)}", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.testTag("converter-cancel")) { Text("Cancel") }
        }
    }
}

/** The three phases as dots on a line: done, now, next. */
@Composable
private fun PhaseSteps(now: ConvertPhase) {
    val c = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        ConvertPhase.entries.forEachIndexed { i, p ->
            val done = p.ordinal < now.ordinal
            val active = p == now
            Box(
                Modifier.size(22.dp).background(if (done || active) c.primary else c.surfaceContainerHighest, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (done) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = c.onPrimary)
                else Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = if (active) c.onPrimary else c.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                p.label, style = MaterialTheme.typography.labelLarge,
                color = if (active) c.onSurface else c.onSurfaceVariant, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
            if (i < ConvertPhase.entries.lastIndex) {
                Box(Modifier.padding(horizontal = 10.dp).width(24.dp).height(2.dp).background(if (done) c.primary else c.outlineVariant))
            }
        }
    }
}

@Composable
private fun ResultCard(s: ConverterState, converter: ModelConverter) {
    val c = MaterialTheme.colorScheme
    val r = s.result ?: return
    val copy = rememberClipboard()
    var copied by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = c.surfaceContainerLow, border = BorderStroke(1.dp, c.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("converter-result")) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).background(c.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.CheckCircle, null, Modifier.size(32.dp), tint = c.primary)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("${r.reference} is ready", style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val took = took(s.finishedAtMs - s.startedAtMs).takeIf { s.startedAtMs > 0 }?.let { " · took $it" }.orEmpty()
                    Text(
                        (if (r.unchanged) "Already in the repository, unchanged" else "Version ${r.version}, a CAVS DB model") + took,
                        style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                    )
                }
            }
            SizeBars(r.bytesBefore, r.bytesAfter, r.precision)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("Saved in")
                PathRow(r.repository, action = converter.revealLabel, onAction = converter::reveal, tag = "converter-reveal")
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("Run it with CAVS Mesh")
                Surface(shape = MaterialTheme.shapes.medium, color = c.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        SelectionContainer(Modifier.weight(1f)) {
                            Text(r.command, style = CodeStyle, modifier = Modifier.padding(vertical = 12.dp).testTag("converter-command"))
                        }
                        IconButton(onClick = { copy(r.command); copied = true }, modifier = Modifier.testTag("converter-copy")) {
                            Icon(if (copied) Icons.Outlined.CheckCircle else Icons.Outlined.ContentCopy, if (copied) "Copied" else "Copy the command")
                        }
                    }
                }
            }
            Button(onClick = converter::startOver, modifier = Modifier.testTag("converter-another")) { Text("Convert another model") }
        }
    }
}

/** Before and after as two bars, the after one as long as its share of the before. */
@Composable
private fun SizeBars(before: Long, after: Long?, precision: String?) {
    val c = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val max = maxOf(before, after ?: 0L).coerceAtLeast(1L)
        Bar("Before", formatBytes(before), before.toFloat() / max, c.outline)
        if (after != null) Bar("After" + (precision?.let { " · $it" } ?: ""), formatBytes(after), after.toFloat() / max, c.primary)
    }
}

@Composable
private fun Bar(label: String, value: String, share: Float, color: androidx.compose.ui.graphics.Color) {
    val c = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.fillMaxWidth().height(12.dp).background(c.surfaceContainerHighest, RoundedCornerShape(6.dp))) {
            Box(Modifier.fillMaxWidth(share.coerceIn(0.02f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(6.dp)))
        }
    }
}

@Composable
private fun ErrorCard(s: ConverterState, onRetry: () -> Unit, onOther: () -> Unit) {
    val c = MaterialTheme.colorScheme
    var details by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = c.surfaceContainerLow, border = BorderStroke(1.dp, c.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("converter-error")) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(c.errorContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(28.dp), tint = c.error)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Couldn't convert it", style = MaterialTheme.typography.titleLarge)
                    Text(s.error ?: "Something went wrong.", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
            }
            if (!s.details.isNullOrBlank()) {
                TextButton(onClick = { details = !details }, modifier = Modifier.testTag("converter-details")) {
                    Text(if (details) "Hide details" else "Show details")
                }
                if (details) {
                    Surface(shape = MaterialTheme.shapes.medium, color = c.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                        SelectionContainer(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                            Text(s.details, style = CodeStyle, modifier = Modifier.padding(12.dp))
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onRetry, modifier = Modifier.testTag("converter-retry")) { Text("Try again") }
                OutlinedButton(onClick = onOther) { Text("Choose another model") }
            }
        }
    }
}
