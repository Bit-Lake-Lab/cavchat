package com.bitlakelab.cavchat.ui.voice

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardVoice
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.feature.voice.VoiceService
import com.bitlakelab.cavchat.media.rememberAudioRecorder
import com.bitlakelab.cavchat.media.rememberMicPermission
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.rememberSystemDictation
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Dictation into the composer: tap, speak, tap again. The chosen engine turns it into text:
 * the platform's (Android's recognizer listens itself; iOS's Speech framework takes the
 * recording) or a speech-to-text model. `--cavchat-dictate=<wav>` feeds a file instead of the
 * microphone, once, for scripts.
 */
@Composable
fun DictateButton(enabled: Boolean, onText: (String) -> Unit) {
    val voice = koinInject<VoiceService>()
    val settings by koinInject<SettingsRepository>().settings.collectAsStateWithLifecycle()
    val requests = koinInject<LaunchRequests>()
    val system = rememberSystemDictation(settings.language, onText) { voice.fail(it) }
    val useSystem = settings.asrEngine == VoiceService.SYSTEM && system != null
    val manager = koinInject<com.bitlakelab.cavchat.models.ModelManager>()
    val status by manager.status.collectAsStateWithLifecycle()
    // shown when something can listen: the platform's dictation, or a speech-to-text model here
    val available = useSystem || remember(status) { voice.asrModels().any { manager.isInstalled(it.id) } } ||
        requests.hasDictation
    val recorder = rememberAudioRecorder()
    val askMic = rememberMicPermission()
    val recording by recorder.recording.collectAsStateWithLifecycle()
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun transcribe(wav: ByteArray, allowDownload: Boolean = false) {
        scope.launch {
            working = true
            try {
                val text = if (useSystem && system!!.fromRecording) system.transcribe(wav) else voice.transcribe(wav, allowDownload)
                if (text.isNotBlank()) onText(text) else voice.fail("Nothing was heard.")
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                voice.fail(com.bitlakelab.cavchat.models.ModelManager.describe(t))
            } finally {
                working = false
            }
        }
    }

    LaunchedEffect(Unit) {
        requests.takeDictation()?.let { path ->
            requests.catalogReady.first { it }
            Files.readBytes(path)?.let { transcribe(it, requests.autoDownload) } ?: voice.fail("No file at $path")
        }
    }

    when {
        !available -> Unit
        working -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
        recording -> IconButton(
            onClick = { recorder.stop()?.let(::transcribe) },
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag("stop-dictation"),
        ) { Icon(Icons.Outlined.Stop, "Stop dictation") }
        else -> IconButton(
            onClick = {
                voice.clearError()
                if (useSystem && !system!!.fromRecording) system.listen()
                else askMic { granted -> if (!(granted && recorder.start())) voice.fail("The microphone is not available.") }
            },
            enabled = enabled, modifier = Modifier.testTag("dictate"),
        ) { Icon(Icons.Outlined.KeyboardVoice, "Dictate", Modifier.size(22.dp)) }
    }
}
