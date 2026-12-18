package com.bitlakelab.iagallery.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.bitlakelab.iagallery.platform.PickKind
import com.bitlakelab.iagallery.ui.common.EnterSendTextField
import com.bitlakelab.iagallery.platform.PickedFile
import com.bitlakelab.iagallery.platform.rememberCameraCapture
import com.bitlakelab.iagallery.platform.rememberFilePicker
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * Text input with send / stop, and attachment buttons when [images] / [audio] are on.
 * [extraActions] holds feature buttons (the microphone, a recorder…).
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
    extraActions: @Composable RowScope.() -> Unit = {},
) {
    val pickImage = rememberFilePicker(PickKind.Image) { f -> onAttach(f.asAttachment(PendingAttachment.Kind.Image)) }
    val camera = rememberCameraCapture { f -> onAttach(f.asAttachment(PendingAttachment.Kind.Image)) }
    val pickAudio = rememberFilePicker(PickKind.Audio) { f ->
        onAttach(PendingAttachment(PendingAttachment.Kind.Audio, f.name, "audio/wav", com.bitlakelab.iagallery.media.AudioFiles.toWav(f.bytes, f.mime) ?: f.bytes))
    }
    Surface(tonalElevation = 2.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.imePadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
            if (attachments.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    attachments.forEach { a -> AttachmentChip(a) { onRemove(a) } }
                }
            }
            val actions: @Composable RowScope.() -> Unit = {
                if (images) {
                    IconButton(onClick = pickImage, enabled = enabled && !busy) { Icon(Icons.Outlined.Image, "Add an image") }
                    if (camera != null) IconButton(onClick = camera, enabled = enabled && !busy) { Icon(Icons.Outlined.PhotoCamera, "Take a photo") }
                }
                if (audio) {
                    IconButton(onClick = pickAudio, enabled = enabled && !busy) { Icon(Icons.Outlined.AudioFile, "Add an audio file") }
                    RecordButton(enabled = enabled && !busy) { wav -> onAttach(PendingAttachment(PendingAttachment.Kind.Audio, "Recording", "audio/wav", wav)) }
                }
                extraActions()
            }
            // on a phone, the attachment buttons get their own row so the text keeps its width
            val stacked = (images || audio) && androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width <
                with(androidx.compose.ui.platform.LocalDensity.current) { 600.dp.roundToPx() }
            if (stacked) Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!stacked) actions()
                val canSend = enabled && !busy && (text.isNotBlank() || attachments.isNotEmpty())
                EnterSendTextField(
                    value = text, onValueChange = onText, onSend = onSend, canSend = canSend,
                    modifier = Modifier.weight(1f).testTag("chat-input"),
                    placeholder = { Text(placeholder) }, maxLines = 6, shape = RoundedCornerShape(24.dp), enabled = enabled,
                )
                if (busy) {
                    FilledIconButton(onClick = onStop, modifier = Modifier.padding(start = 6.dp).testTag("stop")) { Icon(Icons.Outlined.Stop, "Stop") }
                } else {
                    FilledIconButton(
                        onClick = onSend, enabled = enabled && (text.isNotBlank() || attachments.isNotEmpty()),
                        modifier = Modifier.padding(start = 6.dp).testTag("send"),
                    ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
                }
            }
        }
    }
}

/** Tap to record, tap again to stop; stops by itself at [AudioFiles.MAX_SECONDS]. */
@Composable
private fun RecordButton(enabled: Boolean, onRecorded: (ByteArray) -> Unit) {
    val recorder = com.bitlakelab.iagallery.media.rememberAudioRecorder()
    val askMic = com.bitlakelab.iagallery.media.rememberMicPermission()
    val recording by recorder.recording.collectAsStateWithLifecycle()
    val level by recorder.level.collectAsStateWithLifecycle()
    var seconds by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    fun finish() { recorder.stop()?.let(onRecorded) }
    LaunchedEffect(recording) {
        seconds = 0
        while (recording) {
            kotlinx.coroutines.delay(1000)
            seconds++
            if (seconds >= com.bitlakelab.iagallery.media.AudioFiles.MAX_SECONDS) finish()
        }
    }
    if (recording) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.padding(end = 4.dp)) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size((10 + 14 * level.coerceIn(0f, 1f)).dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error),
                )
                Text(" 0:${seconds.toString().padStart(2, '0')}", style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = ::finish, modifier = Modifier.testTag("stop-recording")) { Icon(Icons.Outlined.Stop, "Stop recording") }
            }
        }
    } else {
        IconButton(
            onClick = { askMic { granted -> failed = !(granted && recorder.start()) } },
            enabled = enabled, modifier = Modifier.testTag("record"),
        ) { Icon(Icons.Outlined.Mic, if (failed) "Record (microphone unavailable)" else "Record audio") }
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
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.align(Alignment.TopEnd).size(20.dp)) {
            IconButton(onClick = onRemove, modifier = Modifier.size(20.dp)) { Icon(Icons.Outlined.Close, "Remove", Modifier.size(14.dp)) }
        }
    }
}
