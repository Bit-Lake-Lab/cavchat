package com.bitlakelab.cavchat.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.resources.*
import org.jetbrains.compose.resources.stringResource

/** Once over the app's window: the update dialog whenever [updater] has something to say. */
@Composable
fun UpdateDialogHost(updater: DesktopUpdater) {
    val state by updater.state.collectAsStateWithLifecycle()
    UpdateDialog(
        state,
        windows = updater.target is InstallTarget.WindowsMsi,
        onAccept = updater::accept,
        onLater = updater::later,
        onCancel = updater::cancel,
        onWebsite = updater::openWebsite,
        onClose = updater::close,
    )
}

/** What [state] shows; nothing when idle. */
@Composable
fun UpdateDialog(
    state: UpdateState,
    windows: Boolean,
    onAccept: () -> Unit,
    onLater: () -> Unit,
    onCancel: () -> Unit,
    onWebsite: () -> Unit,
    onClose: () -> Unit,
) {
    if (state == UpdateState.Idle) return
    // only an offer goes away with Esc or a click outside (as "Later"); a running update stays
    val dismiss: () -> Unit = when (state) {
        is UpdateState.Available -> onLater
        is UpdateState.Failed, is UpdateState.Manual -> onClose
        else -> ({})
    }
    val busy = state is UpdateState.Installing || state is UpdateState.Restarting || state is UpdateState.Downloading
    AlertDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(dismissOnBackPress = !busy, dismissOnClickOutside = false),
        modifier = Modifier.widthIn(max = 480.dp).testTag("update-dialog"),
        icon = {
            Icon(
                if (state is UpdateState.Failed) Icons.Outlined.ErrorOutline else Icons.Outlined.SystemUpdateAlt,
                contentDescription = null,
                tint = if (state is UpdateState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text(title(state), modifier = Modifier.testTag("update-title")) },
        text = { Body(state, windows) },
        confirmButton = {
            when (state) {
                is UpdateState.Available ->
                    if (state.canInstall) {
                        Button(onClick = onAccept, modifier = Modifier.testTag("update-install")) { Text(stringResource(Res.string.update_install)) }
                    } else {
                        Button(onClick = onWebsite, modifier = Modifier.testTag("update-website")) { Text(stringResource(Res.string.update_website)) }
                    }
                is UpdateState.Downloading ->
                    TextButton(onClick = onCancel, modifier = Modifier.testTag("update-cancel")) { Text(stringResource(Res.string.update_cancel)) }
                is UpdateState.Manual ->
                    Button(onClick = onClose, modifier = Modifier.testTag("update-ok")) { Text(stringResource(Res.string.update_ok)) }
                is UpdateState.Failed ->
                    if (state.release != null && state.reason != FailReason.Signature) {
                        Button(onClick = onAccept, modifier = Modifier.testTag("update-retry")) { Text(stringResource(Res.string.update_retry)) }
                    } else {
                        Button(onClick = onWebsite, modifier = Modifier.testTag("update-website")) { Text(stringResource(Res.string.update_website)) }
                    }
                else -> Unit
            }
        },
        dismissButton = {
            when (state) {
                is UpdateState.Available ->
                    TextButton(onClick = onLater, modifier = Modifier.testTag("update-later")) { Text(stringResource(Res.string.update_later)) }
                is UpdateState.Failed -> Row {
                    if (state.release != null && state.reason != FailReason.Signature) {
                        TextButton(onClick = onWebsite, modifier = Modifier.testTag("update-website")) { Text(stringResource(Res.string.update_website)) }
                    }
                    TextButton(onClick = onClose, modifier = Modifier.testTag("update-close")) { Text(stringResource(Res.string.update_close)) }
                }
                is UpdateState.Manual ->
                    TextButton(onClick = onWebsite, modifier = Modifier.testTag("update-website")) { Text(stringResource(Res.string.update_website)) }
                else -> Unit
            }
        },
    )
}

@Composable
private fun title(state: UpdateState): String = when (state) {
    is UpdateState.Available -> stringResource(Res.string.update_available_title, state.release.version)
    is UpdateState.Downloading -> stringResource(Res.string.update_downloading_title, state.release.version)
    is UpdateState.Installing -> stringResource(Res.string.update_installing_title, state.release.version)
    is UpdateState.Restarting -> stringResource(Res.string.update_restarting_title)
    is UpdateState.Manual -> stringResource(Res.string.update_manual_title)
    is UpdateState.Failed -> stringResource(Res.string.update_failed_title)
    UpdateState.Idle -> ""
}

@Composable
private fun Body(state: UpdateState, windows: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().testTag("update-body")) {
        when (state) {
            is UpdateState.Available -> Text(
                if (state.canInstall) stringResource(Res.string.update_available_body, state.current, formatBytes(state.release.size))
                else stringResource(Res.string.update_available_body_manual, state.current),
            )
            is UpdateState.Downloading -> {
                val fraction = if (state.total > 0) (state.received.toFloat() / state.total).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().testTag("update-progress"))
                Text(
                    stringResource(Res.string.update_downloading_progress, formatBytes(state.received), formatBytes(state.total)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            is UpdateState.Installing -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("update-progress"))
                Text(stringResource(Res.string.update_installing_body))
                if (state.asksPassword) Text(stringResource(Res.string.update_installing_password), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is UpdateState.Restarting -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("update-progress"))
                Text(stringResource(if (windows) Res.string.update_restarting_body_windows else Res.string.update_restarting_body))
            }
            is UpdateState.Manual -> Text(
                stringResource(if (state.kind == ManualKind.MacDmg) Res.string.update_manual_dmg else Res.string.update_manual_deb),
            )
            is UpdateState.Failed -> Text(
                stringResource(
                    when (state.reason) {
                        FailReason.Network -> Res.string.update_failed_network
                        FailReason.Verification -> Res.string.update_failed_verification
                        FailReason.Signature -> Res.string.update_failed_signature
                        FailReason.Cancelled -> Res.string.update_failed_cancelled
                        FailReason.Install -> Res.string.update_failed_install
                    },
                ),
                modifier = Modifier.testTag("update-error"),
            )
            UpdateState.Idle -> Unit
        }
    }
}
