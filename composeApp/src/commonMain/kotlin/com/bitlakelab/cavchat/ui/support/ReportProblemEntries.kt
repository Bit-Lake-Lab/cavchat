package com.bitlakelab.cavchat.ui.support

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.Route
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.resources.report_entry_subtitle
import com.bitlakelab.cavchat.resources.report_title
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/** How a report names the screen it was opened from. */
fun reportScreen(route: Route?): String = when (route) {
    null, Route.Home -> "chat"
    Route.Settings -> "settings"
    Route.Skills -> "skills"
    Route.CavCode -> "cavcode"
    is Route.CavCodeHost -> "cavcode_host"
    is Route.CavCodeSession -> "cavcode_session"
    Route.Tools -> "tools"
    Route.Converter -> "tools_converter"
    Route.Esp32 -> "tools_esp32"
}

/** Settings › Help: a row that opens the form. Nothing when the build has no support key. */
@Composable
fun ReportProblemRow(screen: String, launcher: ReportProblemLauncher = koinInject()) {
    if (!launcher.available) return
    Surface(
        onClick = { launcher.open(screen) }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag("settings-report-problem"),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Feedback, null)
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.report_title), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(Res.string.report_entry_subtitle),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
        }
    }
}

/** An item of a menu (the chat's ⋮, the account's) that opens the form. Nothing without a support key. */
@Composable
fun ReportProblemMenuItem(screen: String, onOpened: () -> Unit, tag: String, launcher: ReportProblemLauncher = koinInject()) {
    if (!launcher.available) return
    DropdownMenuItem(
        text = { Text(stringResource(Res.string.report_title)) },
        leadingIcon = { Icon(Icons.Outlined.Feedback, null) },
        onClick = { onOpened(); launcher.open(screen) },
        modifier = Modifier.testTag(tag),
    )
}
