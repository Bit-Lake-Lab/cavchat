package com.bitlakelab.iagallery.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bitlakelab.iagallery.feature.chat.ChatMessageRecord
import com.bitlakelab.iagallery.feature.chat.MessageRole
import com.bitlakelab.iagallery.feature.chat.MessageStats
import com.bitlakelab.iagallery.platform.rememberClipboard
import com.bitlakelab.iagallery.platform.rememberTextSharer
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownAnimations
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.intellij.markdown.parser.CancellationToken
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.decodeToImageBitmap

@Composable
fun MessageList(
    messages: List<ChatMessageRecord>,
    busy: Boolean,
    readMedia: (String) -> ByteArray?,
    modifier: Modifier = Modifier,
    agentName: String = "Model",
    onSpeak: ((String) -> Unit)? = null,
    extra: @Composable (ChatMessageRecord) -> Unit = {},
) {
    val state = rememberLazyListState()
    val follow = rememberFollowBottom(state, messages)
    val last = messages.lastOrNull()
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = state, modifier = Modifier.fillMaxSize().nestedScroll(follow.connection).testTag("messages"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(messages, key = { it.id }) { m ->
                when (m.role) {
                    MessageRole.User -> UserBubble(m, readMedia)
                    MessageRole.Assistant -> AssistantMessage(m, busy && m.id == last?.id, agentName, onSpeak, extra)
                    MessageRole.Tool -> ToolMessage(m, readMedia)
                    MessageRole.Info -> InfoMessage(m.text)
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
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.testTag("scroll-to-bottom"),
            ) { Icon(Icons.Outlined.KeyboardArrowDown, "Scroll to the bottom") }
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
fun rememberFollowBottom(state: LazyListState, messages: List<ChatMessageRecord>): FollowBottom {
    val follow = remember { FollowBottom() }
    // a message the user just sent brings the list back to the end
    val lastUserId = messages.lastOrNull { it.role == MessageRole.User }?.id
    LaunchedEffect(lastUserId) {
        if (lastUserId != null) { follow.following = true; state.scrollToEnd() }
    }
    LaunchedEffect(state) {
        // grew past the end while following: go to the new end (once per change, no animation)
        launch {
            snapshotFlow { follow.following && state.canScrollForward }
                .collect { behind -> if (behind && !state.isScrollInProgress) state.scrollToEnd() }
        }
        // the user scrolled back to the end: follow again
        launch {
            snapshotFlow { state.canScrollForward }.collect { more -> if (!more) follow.following = true }
        }
    }
    return follow
}

/** Puts the end of the last item at the bottom of the viewport. */
suspend fun LazyListState.scrollToEnd() {
    val n = layoutInfo.totalItemsCount
    if (n == 0) return
    // an offset past the item's end: the list stops at its real end
    scrollToItem(n - 1, scrollOffset = Int.MAX_VALUE / 4)
}

@Composable
private fun UserBubble(m: ChatMessageRecord, readMedia: (String) -> ByteArray?) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        m.images.forEach { p ->
            val bmp = remember(p) { readMedia(p)?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() } }
            if (bmp != null) {
                Image(
                    bmp, contentDescription = "Attached image", contentScale = ContentScale.Crop,
                    modifier = Modifier.padding(bottom = 4.dp).size(180.dp).clip(RoundedCornerShape(16.dp)),
                )
            }
        }
        m.audio.forEach { p -> AudioClip(p, readMedia) }
        if (m.text.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp, 4.dp, 20.dp, 20.dp), color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 560.dp),
            ) {
                Text(m.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun AudioClip(path: String, readMedia: (String) -> ByteArray?) {
    val player = com.bitlakelab.iagallery.media.rememberAudioPlayer()
    val playing by player.playing.collectAsStateWithLifecycle()
    val bytes = remember(path) { readMedia(path) }
    val seconds = remember(bytes) { bytes?.let { com.bitlakelab.iagallery.media.Wav.info(it)?.durationMs }?.let { it / 1000.0 } }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.padding(bottom = 4.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (playing) player.stop() else bytes?.let(player::play) }, enabled = bytes != null) {
                Icon(if (playing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, if (playing) "Stop" else "Play")
            }
            Icon(Icons.Outlined.GraphicEq, null)
            Spacer(Modifier.size(6.dp))
            Text("Audio clip" + (seconds?.let { " · ${oneDecimal(it)} s" } ?: ""), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 12.dp))
        }
    }
}

@Composable
private fun AssistantMessage(
    m: ChatMessageRecord,
    streaming: Boolean,
    agentName: String,
    onSpeak: ((String) -> Unit)?,
    extra: @Composable (ChatMessageRecord) -> Unit,
) {
    val copy = rememberClipboard()
    val share = rememberTextSharer()
    var showStats by rememberSaveable(m.id) { mutableStateOf(false) }
    var showThinking by rememberSaveable(m.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().widthIn(max = 760.dp).testTag("answer")) {
        Text(agentName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        m.reasoning?.takeIf { it.isNotBlank() }?.let { thoughts ->
            Row(Modifier.clickable { showThinking = !showThinking }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Show thinking", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(if (showThinking) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
            }
            AnimatedVisibility(showThinking) {
                Text(
                    thoughts, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(10.dp),
                )
            }
        }
        when {
            m.text.isEmpty() && streaming -> TypingDots()
            m.text.isNotEmpty() -> ChatMarkdown(m.text, Modifier.fillMaxWidth())
        }
        m.toolCalls.forEach { call ->
            Text(
                "→ ${call.name}(${call.argumentsJson})", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 4.dp),
            )
        }
        m.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (m.finishReason == "cancelled") Text("Stopped", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        if (m.finishReason == "length") Text("Reached the token limit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        extra(m)
        if (!streaming && (m.text.isNotEmpty() || m.stats != null)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { copy(m.text) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.ContentCopy, "Copy", Modifier.size(18.dp)) }
                IconButton(onClick = { share(m.text) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.Share, "Share", Modifier.size(18.dp)) }
                if (onSpeak != null) IconButton(onClick = { onSpeak(m.text) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.VolumeUp, "Read aloud", Modifier.size(18.dp)) }
                if (m.stats != null) {
                    IconButton(onClick = { showStats = !showStats }, modifier = Modifier.size(36.dp).testTag("stats-toggle")) {
                        Icon(Icons.Outlined.Insights, "Stats", Modifier.size(18.dp))
                    }
                }
            }
        }
        if (showStats) m.stats?.let { StatsCard(it) }
    }
}

/**
 * Markdown that stays on screen while it streams: the last render is kept while the new text is
 * parsed (no blank frame per token), and text blocks do not animate their size.
 */
@Composable
fun ChatMarkdown(text: String, modifier: Modifier = Modifier) {
    val flavour = remember { GFMFlavourDescriptor() }
    val parser = remember(flavour) { MarkdownParser(flavour, cancellationToken = CancellationToken.NonCancellable) }
    val animations = markdownAnimations(animateTextSize = { this })
    com.mikepenz.markdown.compose.Markdown(
        content = text, colors = markdownColor(), typography = markdownTypography(),
        modifier = modifier, flavour = flavour, parser = parser, animations = animations,
        components = markdownComponents(checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) }),
        retainState = true,
    )
}

@Composable
fun StatsCard(s: MessageStats) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("stats")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            StatRow("Time to first token", "${seconds(s.ttftMs)} s")
            StatRow("Prefill speed", "${oneDecimal(s.prefillTps)} tokens/s")
            StatRow("Decode speed", "${oneDecimal(s.decodeTps)} tokens/s")
            StatRow("Latency", "${seconds(s.latencyMs)} s")
            StatRow("Tokens", "${s.promptTokens} in · ${s.completionTokens} out" + if (s.reusedTokens > 0) " · ${s.reusedTokens} reused" else "")
            if (s.imageMs > 0) StatRow("Image encoding", "${seconds(s.imageMs)} s")
            if (s.audioMs > 0) StatRow("Audio encoding", "${seconds(s.audioMs)} s")
            if (s.loadMs > 0) StatRow("Load", "${seconds(s.loadMs)} s")
            if (s.engine.isNotEmpty()) StatRow("Engine", s.engine + if (s.device.isNotEmpty()) " · ${s.device}" else "")
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.widthIn(min = 240.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(Modifier.size(12.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ToolMessage(m: ChatMessageRecord, readMedia: (String) -> ByteArray?) {
    val card = m.card
    val actions = org.koin.compose.koinInject<com.bitlakelab.iagallery.platform.PlatformActions>()
    var raw by rememberSaveable(m.id) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                card?.title ?: "Tool · ${m.toolName ?: "result"}",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.clickable { raw = !raw },
            )
            card?.text?.takeIf { it.isNotBlank() }?.let {
                Text(it.take(600), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            card?.imagePath?.let { path ->
                val bmp = remember(path) { readMedia(path)?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() } }
                if (bmp != null) Image(bmp, card.title, modifier = Modifier.size(220.dp).clip(RoundedCornerShape(8.dp)))
            }
            card?.url?.let { url ->
                if (com.bitlakelab.iagallery.platform.inlineWebViews) {
                    com.bitlakelab.iagallery.platform.WebPage(url, Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(8.dp)), iframe = card.iframe)
                }
            }
            val open = card?.openUrl ?: card?.url?.takeIf { !com.bitlakelab.iagallery.platform.inlineWebViews }
            if (open != null) {
                androidx.compose.material3.TextButton(onClick = { actions.openUrl(open) }) { Text(if (open.startsWith("file:")) "Open the page" else "Open") }
            }
            if (raw || card == null) {
                Text(m.text.take(800), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f))
            }
        }
    }
}

@Composable
fun InfoMessage(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun TypingDots() {
    Text("…", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.outline, modifier = Modifier.height(28.dp))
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
