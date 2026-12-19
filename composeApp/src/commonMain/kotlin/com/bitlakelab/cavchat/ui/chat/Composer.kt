package com.bitlakelab.cavchat.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.platform.PickKind
import com.bitlakelab.cavchat.platform.PickedFile
import com.bitlakelab.cavchat.platform.rememberCameraCapture
import com.bitlakelab.cavchat.platform.rememberFilePicker
import com.bitlakelab.cavchat.ui.common.rememberEnterSendState
import org.jetbrains.compose.resources.decodeToImageBitmap

/** The widest the conversation and its composer get on a wide window. */
val ConversationMaxWidth = 760.dp

/**
 * What the composer offers for the model in use: one button for each kind of attachment the model
 * takes (images, videos, audio), and text files for any model.
 */
data class ComposerCapabilities(
    val images: Boolean = false,
    val video: Boolean = false,
    val audio: Boolean = false,
    val files: Boolean = false,
)

/**
 * The chat input, docked under the conversation: a rounded box that grows to about eight lines,
 * a row of buttons for what the model takes ([capabilities]: an image or a photo, a video, a
 * voice message or an audio file, a text file), the feature buttons ([extraActions]: thinking,
 * skills; [trailingActions]: dictation), and send, which turns into stop while an answer is
 * written. Enter sends and Shift+Enter breaks the line on a physical keyboard. When [enabled] is
 * false the box says why ([placeholder]). Attachments the model does not take ([isSupported])
 * show greyed. [working] is a note while an attachment is being read (a video).
 */
@Composable
fun Composer(
    text: String,
    onText: (String) -> Unit,
    attachments: List<PendingAttachment>,
    onAttach: (PendingAttachment) -> Unit,
    onRemove: (PendingAttachment) -> Unit,
    busy: Boolean,
    enabled: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    capabilities: ComposerCapabilities,
    placeholder: String,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    onPickVideo: ((PickedFile) -> Unit)? = null,
    onError: (String) -> Unit = {},
    isSupported: (PendingAttachment) -> Boolean = { true },
    working: String? = null,
    extraActions: @Composable RowScope.() -> Unit = {},
    trailingActions: @Composable RowScope.() -> Unit = {},
    /** Chips before the attachments (the skill picked for the message). */
    header: (@Composable RowScope.() -> Unit)? = null,
    /** A panel just above the box (the skills matching a typed /). */
    above: (@Composable () -> Unit)? = null,
) {
    val pickImage = rememberFilePicker(PickKind.Image) { f -> onAttach(f.asAttachment(PendingAttachment.Kind.Image)) }
    val camera = rememberCameraCapture { f -> onAttach(f.asAttachment(PendingAttachment.Kind.Image)) }
    val pickVideo = rememberFilePicker(PickKind.Video) { f -> onPickVideo?.invoke(f) }
    val pickAudio = rememberFilePicker(PickKind.Audio) { f ->
        val wav = com.bitlakelab.cavchat.media.AudioFiles.toWav(f.bytes, f.mime)
        if (wav != null) onAttach(PendingAttachment(PendingAttachment.Kind.Audio, f.name, "audio/wav", wav))
        else onError("\u201C${f.name}\u201D could not be read as audio.")
    }
    val pickText = rememberFilePicker(PickKind.Text) { f ->
        try { onAttach(Attachments.textFile(f)) } catch (e: Attachments.Failed) { onError(e.message.orEmpty()) }
    }
    val recorder = com.bitlakelab.cavchat.media.rememberAudioRecorder()
    val askMic = com.bitlakelab.cavchat.media.rememberMicPermission()
    val recording by recorder.recording.collectAsStateWithLifecycle()
    val canSend = enabled && !busy && working == null && (text.isNotBlank() || attachments.any(isSupported))
    val state = rememberEnterSendState(text)
    val send by rememberUpdatedState(onSend)
    val sendable by rememberUpdatedState(canSend)
    val textChanged by rememberUpdatedState(onText)
    val colors = MaterialTheme.colorScheme
    val attachEnabled = enabled && !busy && !recording && working == null

    Column(
        modifier.fillMaxWidth().imePadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (above != null) {
            Box(Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().padding(bottom = 6.dp)) { above() }
        }
        Surface(
            shape = RoundedCornerShape(26.dp), color = colors.surfaceContainer,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().testTag("composer"),
        ) {
            Column(Modifier.padding(6.dp)) {
                if (attachments.isNotEmpty() || working != null || header != null) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(start = 6.dp, top = 6.dp, end = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        header?.invoke(this)
                        attachments.forEach { a -> AttachmentChip(a, supported = isSupported(a)) { onRemove(a) } }
                        if (working != null) WorkingChip(working)
                    }
                }
                BasicTextField(
                    value = state.field,
                    onValueChange = { state.onValueChange(it, textChanged) },
                    enabled = enabled,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    minLines = 1, maxLines = 8,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
                        .onPreviewKeyEvent { e -> state.onKey(e, sendable, send, textChanged) }
                        .testTag("chat-input"),
                    decorationBox = { inner ->
                        Box {
                            if (state.field.text.isEmpty()) {
                                Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, maxLines = 2)
                            }
                            inner()
                        }
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (recording) {
                        RecordingPill(recorder) { wav -> onAttach(PendingAttachment(PendingAttachment.Kind.Audio, "Voice message", "audio/wav", wav)) }
                    } else {
                        if (capabilities.images) {
                            if (camera != null) {
                                ComposerMenuButton(Icons.Outlined.Image, "Add an image", "attach-image", attachEnabled) { close ->
                                    DropdownMenuItem(text = { Text("Photo or image") }, leadingIcon = { Icon(Icons.Outlined.Image, null) }, onClick = { close(); pickImage() })
                                    DropdownMenuItem(text = { Text("Take a photo") }, leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) }, onClick = { close(); camera() })
                                }
                            } else {
                                ComposerButton(Icons.Outlined.Image, "Add an image", "attach-image", attachEnabled, pickImage)
                            }
                        }
                        if (capabilities.video && onPickVideo != null) {
                            ComposerButton(Icons.Outlined.Movie, if (capabilities.audio) "Add a video (pictures and sound)" else "Add a video", "attach-video", attachEnabled, pickVideo)
                        }
                        if (capabilities.audio) {
                            ComposerMenuButton(Icons.Outlined.GraphicEq, "Add audio", "attach-audio", attachEnabled) { close ->
                                DropdownMenuItem(
                                    text = { Text("Record a voice message") }, leadingIcon = { Icon(Icons.Outlined.Mic, null) },
                                    onClick = { close(); askMic { granted -> if (granted && !recorder.start()) onError("The microphone is not available.") } },
                                    modifier = Modifier.testTag("record"),
                                )
                                DropdownMenuItem(text = { Text("Audio file") }, leadingIcon = { Icon(Icons.Outlined.AudioFile, null) }, onClick = { close(); pickAudio() })
                            }
                        }
                        if (capabilities.files) {
                            ComposerButton(Icons.Outlined.AttachFile, "Add a text file", "attach-file", attachEnabled, pickText)
                        }
                    }
                    extraActions()
                    Spacer(Modifier.weight(1f))
                    trailingActions()
                    if (busy) {
                        FilledIconButton(
                            onClick = onStop, modifier = Modifier.size(36.dp).testTag("stop"),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.onSurface, contentColor = colors.surface),
                        ) { Icon(Icons.Filled.Stop, "Stop", Modifier.size(18.dp)) }
                    } else {
                        FilledIconButton(
                            onClick = onSend, enabled = canSend, modifier = Modifier.size(36.dp).testTag("send"),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = colors.onSurface, contentColor = colors.surface,
                                disabledContainerColor = colors.onSurface.copy(alpha = 0.12f), disabledContentColor = colors.onSurface.copy(alpha = 0.38f),
                            ),
                        ) { Icon(Icons.Filled.ArrowUpward, "Send", Modifier.size(20.dp)) }
                    }
                    Spacer(Modifier.width(2.dp))
                }
            }
        }
        if (footnote != null) {
            Text(
                footnote, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** An icon button of the composer, with its name as a tooltip (hover, or a long press). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerButton(icon: ImageVector, label: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(40.dp).testTag(tag)) { Icon(icon, label, Modifier.size(22.dp)) }
    }
}

/** A composer button that opens a short menu ([items] gets the function that closes it). */
@Composable
fun ComposerMenuButton(icon: ImageVector, label: String, tag: String, enabled: Boolean, items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ComposerButton(icon, label, tag, enabled) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

@Composable
private fun WorkingChip(text: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(width = 168.dp, height = 64.dp).testTag("attachment-working")) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 2)
        }
    }
}

/** A recording in progress: its level and time, and stop; stops by itself at [AudioFiles.MAX_SECONDS]. */
@Composable
private fun RecordingPill(recorder: com.bitlakelab.cavchat.media.AudioRecorder, onRecorded: (ByteArray) -> Unit) {
    val level by recorder.level.collectAsStateWithLifecycle()
    var seconds by remember { mutableIntStateOf(0) }
    fun finish() { recorder.stop()?.let(onRecorded) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000)
            seconds++
            if (seconds >= com.bitlakelab.cavchat.media.AudioFiles.MAX_SECONDS) { finish(); break }
        }
    }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.padding(horizontal = 4.dp)) {
        Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size((8 + 10 * level.coerceIn(0f, 1f)).dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
            Text(" 0:${seconds.toString().padStart(2, '0')}", style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = ::finish, modifier = Modifier.size(36.dp).testTag("stop-recording")) { Icon(Icons.Outlined.Stop, "Stop recording", Modifier.size(18.dp)) }
        }
    }
}

private fun PickedFile.asAttachment(kind: PendingAttachment.Kind) = PendingAttachment(kind, name, mime, bytes)

@Composable
private fun AttachmentChip(a: PendingAttachment, supported: Boolean, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AttachmentTile(a, supported, onRemove)
        // what is missing from it (a video's sound), next to it
        a.note?.let {
            Text(
                it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3, modifier = Modifier.widthIn(max = 180.dp).testTag("attachment-note"),
            )
        }
    }
}

@Composable
private fun AttachmentTile(a: PendingAttachment, supported: Boolean, onRemove: () -> Unit) {
    Box(Modifier.alpha(if (supported) 1f else 0.38f).testTag(if (supported) "attachment" else "attachment-unsupported")) {
        when (a.kind) {
            PendingAttachment.Kind.Image, PendingAttachment.Kind.Video -> {
                val bmp = remember(a) { runCatching { a.bytes.decodeToImageBitmap() }.getOrNull() }
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    if (bmp != null) Image(bmp, a.name, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp))
                    if (a.kind == PendingAttachment.Kind.Video) {
                        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.55f), modifier = Modifier.size(26.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.PlayArrow, "Video: ${a.name}", Modifier.size(18.dp), tint = Color.White) }
                        }
                    }
                }
            }
            PendingAttachment.Kind.Audio -> Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(64.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.GraphicEq, a.name) }
            }
            PendingAttachment.Kind.Text -> Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.height(64.dp).widthIn(min = 120.dp, max = 200.dp)) {
                Row(Modifier.padding(start = 10.dp, end = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(a.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Text file", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(20.dp)) {
            IconButton(onClick = onRemove, modifier = Modifier.size(20.dp)) {
                Icon(Icons.Outlined.Close, "Remove ${a.name}", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
    }
}
