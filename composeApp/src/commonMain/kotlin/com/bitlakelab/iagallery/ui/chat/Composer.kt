package com.bitlakelab.iagallery.ui.chat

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
import androidx.compose.material.icons.outlined.Add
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
import com.bitlakelab.iagallery.platform.PickKind
import com.bitlakelab.iagallery.platform.PickedFile
import com.bitlakelab.iagallery.platform.rememberCameraCapture
import com.bitlakelab.iagallery.platform.rememberFilePicker
import com.bitlakelab.iagallery.ui.common.rememberEnterSendState
import org.jetbrains.compose.resources.decodeToImageBitmap

/** The widest the conversation and its composer get on a wide window. */
val ConversationMaxWidth = 760.dp

/**
 * The chat input, docked under the conversation: a rounded box that grows to about eight lines,
 * "+" for attachments when the model takes them (images from the gallery, the camera or a file;
 * an audio file or a recording), feature buttons ([extraActions]: dictation…), and send, which
 * turns into stop while an answer is written. Enter sends and Shift+Enter breaks the line on a
 * physical keyboard. When [enabled] is false the box says why ([placeholder]).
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
    images: Boolean,
    audio: Boolean,
    placeholder: String,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    extraActions: @Composable RowScope.() -> Unit = {},
) {
    val pickImage = rememberFilePicker(PickKind.Image) { f -> onAttach(f.asAttachment(PendingAttachment.Kind.Image)) }
    val camera = rememberCameraCapture { f -> onAttach(f.asAttachment(PendingAttachment.Kind.Image)) }
    val pickAudio = rememberFilePicker(PickKind.Audio) { f ->
        onAttach(PendingAttachment(PendingAttachment.Kind.Audio, f.name, "audio/wav", com.bitlakelab.iagallery.media.AudioFiles.toWav(f.bytes, f.mime) ?: f.bytes))
    }
    val recorder = com.bitlakelab.iagallery.media.rememberAudioRecorder()
    val askMic = com.bitlakelab.iagallery.media.rememberMicPermission()
    val recording by recorder.recording.collectAsStateWithLifecycle()
    val canSend = enabled && !busy && (text.isNotBlank() || attachments.isNotEmpty())
    val state = rememberEnterSendState(text)
    val send by rememberUpdatedState(onSend)
    val sendable by rememberUpdatedState(canSend)
    val textChanged by rememberUpdatedState(onText)
    val colors = MaterialTheme.colorScheme

    Column(
        modifier.fillMaxWidth().imePadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp), color = colors.surfaceContainer,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.widthIn(max = ConversationMaxWidth).fillMaxWidth().testTag("composer"),
        ) {
            Column(Modifier.padding(6.dp)) {
                if (attachments.isNotEmpty()) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(start = 6.dp, top = 6.dp, end = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) { attachments.forEach { a -> AttachmentChip(a) { onRemove(a) } } }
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
                    if (images || audio) {
                        AttachMenu(
                            enabled = enabled && !busy && !recording,
                            onImage = pickImage.takeIf { images }, onCamera = camera.takeIf { images },
                            onAudioFile = pickAudio.takeIf { audio },
                            onRecord = if (audio) ({ askMic { granted -> if (granted) recorder.start() } }) else null,
                        )
                    }
                    if (recording) {
                        RecordingPill(recorder) { wav -> onAttach(PendingAttachment(PendingAttachment.Kind.Audio, "Recording", "audio/wav", wav)) }
                    }
                    extraActions()
                    Spacer(Modifier.weight(1f))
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

@Composable
private fun AttachMenu(
    enabled: Boolean,
    onImage: (() -> Unit)?,
    onCamera: (() -> Unit)?,
    onAudioFile: (() -> Unit)?,
    onRecord: (() -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("attach")) {
            Icon(Icons.Outlined.Add, "Add photos or audio")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            onImage?.let { f ->
                DropdownMenuItem(text = { Text("Photo or image") }, leadingIcon = { Icon(Icons.Outlined.Image, null) }, onClick = { open = false; f() })
            }
            onCamera?.let { f ->
                DropdownMenuItem(text = { Text("Take a photo") }, leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) }, onClick = { open = false; f() })
            }
            onAudioFile?.let { f ->
                DropdownMenuItem(text = { Text("Audio file") }, leadingIcon = { Icon(Icons.Outlined.AudioFile, null) }, onClick = { open = false; f() })
            }
            onRecord?.let { f ->
                DropdownMenuItem(
                    text = { Text("Record audio") }, leadingIcon = { Icon(Icons.Outlined.Mic, null) },
                    onClick = { open = false; f() }, modifier = Modifier.testTag("record"),
                )
            }
        }
    }
}

/** A recording in progress: its level and time, and stop; stops by itself at [AudioFiles.MAX_SECONDS]. */
@Composable
private fun RecordingPill(recorder: com.bitlakelab.iagallery.media.AudioRecorder, onRecorded: (ByteArray) -> Unit) {
    val level by recorder.level.collectAsStateWithLifecycle()
    var seconds by remember { mutableIntStateOf(0) }
    fun finish() { recorder.stop()?.let(onRecorded) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000)
            seconds++
            if (seconds >= com.bitlakelab.iagallery.media.AudioFiles.MAX_SECONDS) { finish(); break }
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
private fun AttachmentChip(a: PendingAttachment, onRemove: () -> Unit) {
    Box {
        if (a.kind == PendingAttachment.Kind.Image) {
            val bmp = remember(a) { runCatching { a.bytes.decodeToImageBitmap() }.getOrNull() }
            if (bmp != null) Image(bmp, a.name, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
        } else {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(64.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.GraphicEq, a.name) }
            }
        }
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(20.dp)) {
            IconButton(onClick = onRemove, modifier = Modifier.size(20.dp)) {
                Icon(Icons.Outlined.Close, "Remove", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
    }
}
