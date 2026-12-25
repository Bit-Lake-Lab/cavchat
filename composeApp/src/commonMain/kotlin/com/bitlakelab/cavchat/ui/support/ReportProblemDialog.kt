package com.bitlakelab.cavchat.ui.support

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.platform.PickKind
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.platform.rememberFilePicker
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.resources.*
import com.bitlakelab.cavchat.support.FormProblem
import com.bitlakelab.cavchat.support.ReportDetails
import com.bitlakelab.cavchat.support.ReportImage
import com.bitlakelab.cavchat.support.ReportType
import com.bitlakelab.cavchat.support.Reporter
import com.bitlakelab.cavchat.support.SupportError
import com.bitlakelab.cavchat.support.SupportLimits
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Once at the app's root: shows "Report a problem" whenever the [ReportProblemLauncher] asks for
 * it. The form's state lives in [ReportProblemViewModel], kept with the app's root, so closing
 * the form keeps what was typed.
 */
@Composable
fun ReportProblemHost(launcher: ReportProblemLauncher = koinInject(), launch: LaunchRequests = koinInject()) {
    // the launch option `report=<screen>` opens it at start (scripts, screenshots)
    LaunchedEffect(Unit) { launch.options.values["report"]?.let { launcher.open(it.ifBlank { "launch" }) } }
    val request by launcher.request.collectAsStateWithLifecycle()
    val r = request ?: return
    val vm = koinViewModel<ReportProblemViewModel>()
    LaunchedEffect(r) { vm.start(r.screen, r.prefill) }
    ReportProblemDialog(vm, onDismiss = { vm.closed(); launcher.close() })
}

/** The form, full screen on a phone and a card on a wide window, then the ticket's number. */
@Composable
fun ReportProblemDialog(vm: ReportProblemViewModel, onDismiss: () -> Unit, actions: PlatformActions = koinInject()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val sending = state is ReportUiState.Sending
    Dialog(
        onDismissRequest = { if (!sending) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !sending, dismissOnClickOutside = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val compact = maxWidth < 600.dp
            Surface(
                shape = if (compact) RectangleShape else RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp,
                modifier = (
                    if (compact) Modifier.fillMaxSize()
                    else Modifier.widthIn(max = 640.dp).fillMaxWidth(0.92f).heightIn(max = maxHeight * 0.92f)
                    ).testTag("report-dialog"),
            ) {
                when (val s = state) {
                    is ReportUiState.Sent -> SentContent(s, compact, onOpen = { link -> actions.openUrl(link) }, onDone = onDismiss)
                    is ReportUiState.WithForm -> FormContent(vm, s, compact, onDismiss)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormContent(vm: ReportProblemViewModel, s: ReportUiState.WithForm, compact: Boolean, onDismiss: () -> Unit) {
    val preparing by vm.preparingImages.collectAsStateWithLifecycle()
    val form = s.form
    val editable = s !is ReportUiState.Sending
    val problems = (s as? ReportUiState.Editing)?.problems.orEmpty()
    val account = s.reporter as? Reporter.Account
    val pickImage = rememberFilePicker(PickKind.Image) { vm.addImage(it) }

    // a phone: the buttons stay at the foot of the screen; a window: the card is as tall as the form
    Column((if (compact) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).imePadding()) {
        Header(stringResource(Res.string.report_title), onClose = onDismiss, closeEnabled = editable)
        Column(
            Modifier.weight(1f, fill = compact).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(Res.string.report_intro),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Label(stringResource(Res.string.report_type_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ReportType.entries.forEach { t ->
                    FilterChip(
                        selected = form.type == t, onClick = { vm.setType(t) }, enabled = editable,
                        label = { Text(stringResource(typeLabel(t))) },
                        modifier = Modifier.testTag("report-type-${t.wire}"),
                    )
                }
            }

            Field(
                value = form.title, onChange = vm::setTitle, label = Res.string.report_field_title,
                hint = Res.string.report_field_title_hint, max = SupportLimits.TITLE_MAX, enabled = editable,
                problem = if (FormProblem.TitleMissing in problems) Res.string.report_problem_title else null,
                tag = "report-title",
            )
            Field(
                value = form.description, onChange = vm::setDescription, label = Res.string.report_field_description,
                hint = Res.string.report_field_description_hint, max = SupportLimits.DESCRIPTION_MAX, enabled = editable,
                problem = if (FormProblem.DescriptionMissing in problems) Res.string.report_problem_description else null,
                lines = 5, tag = "report-description",
            )

            Images(
                images = form.images, preparing = preparing, enabled = editable,
                onAdd = pickImage, onRemove = vm::removeImage,
                problem = if (FormProblem.ImagesTooLarge in problems) Res.string.report_problem_images else null,
            )
            (s as? ReportUiState.Editing)?.notice?.let { n -> Note(stringResource(noticeText(n)), onDismiss = vm::dismissNotice, tag = "report-notice") }

            val nameField: @Composable (Modifier) -> Unit = { m ->
                Field(
                    value = form.name, onChange = vm::setName, label = Res.string.report_field_name, max = SupportLimits.NAME_MAX,
                    enabled = editable, readOnly = account?.name != null, words = true, modifier = m,
                    problem = if (FormProblem.NameMissing in problems) Res.string.report_problem_name else null,
                    tag = "report-name",
                )
            }
            val emailField: @Composable (Modifier) -> Unit = { m ->
                Field(
                    value = form.email, onChange = vm::setEmail, label = Res.string.report_field_email, max = SupportLimits.EMAIL_MAX,
                    enabled = editable, readOnly = account?.email != null, email = true, modifier = m,
                    problem = if (FormProblem.EmailInvalid in problems) Res.string.report_problem_email else null,
                    tag = "report-email",
                )
            }
            if (compact) {
                nameField(Modifier.fillMaxWidth())
                emailField(Modifier.fillMaxWidth())
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    nameField(Modifier.weight(1f))
                    emailField(Modifier.weight(1.3f))
                }
            }
            Text(
                stringResource(if (account != null) Res.string.report_identity_signed_in else Res.string.report_identity_anonymous),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(if (account != null) "report-identity-account" else "report-identity-anonymous"),
            )

            DetailsCard(s.details)
            Spacer(Modifier.size(4.dp))
        }
        // why it did not go, above the buttons, where it is seen whatever the scroll
        val banner = when {
            s is ReportUiState.Failed -> errorMessage(s.error)
            problems.isNotEmpty() -> stringResource(Res.string.report_problem_summary)
            else -> null
        }
        banner?.let { ErrorBanner(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss, enabled = editable, modifier = Modifier.testTag("report-cancel")) {
                Text(stringResource(Res.string.report_cancel))
            }
            Button(onClick = vm::send, enabled = editable && preparing == 0, modifier = Modifier.testTag("report-send")) {
                if (!editable) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    stringResource(
                        when (s) {
                            is ReportUiState.Sending -> Res.string.report_sending
                            is ReportUiState.Failed -> Res.string.report_retry
                            else -> Res.string.report_send
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun Header(title: String, onClose: () -> Unit, closeEnabled: Boolean) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
        IconButton(onClick = onClose, enabled = closeEnabled, modifier = Modifier.testTag("report-close")) {
            Icon(Icons.Outlined.Close, stringResource(Res.string.report_close))
        }
    }
}

@Composable
private fun Label(text: String) = Text(
    text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(bottom = 0.dp).semantics { heading() },
)

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: StringResource,
    max: Int,
    enabled: Boolean,
    tag: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    hint: StringResource? = null,
    problem: StringResource? = null,
    lines: Int = 1,
    readOnly: Boolean = false,
    email: Boolean = false,
    words: Boolean = false,
) {
    val single = lines == 1
    OutlinedTextField(
        value = value, onValueChange = onChange, enabled = enabled, readOnly = readOnly,
        label = { Text(stringResource(label)) },
        placeholder = hint?.let { { Text(stringResource(it)) } },
        isError = problem != null,
        supportingText = when {
            problem != null -> ({ Text(stringResource(problem), modifier = Modifier.testTag("$tag-problem")) })
            // the count once it nears the limit
            value.length > max * 3 / 4 -> ({ Text(stringResource(Res.string.report_field_count, value.length, max)) })
            else -> null
        },
        singleLine = single, minLines = lines, maxLines = if (single) 1 else lines + 6,
        keyboardOptions = KeyboardOptions(
            capitalization = when {
                email -> KeyboardCapitalization.None
                words -> KeyboardCapitalization.Words
                else -> KeyboardCapitalization.Sentences
            },
            autoCorrectEnabled = !email && !words,
            keyboardType = if (email) KeyboardType.Email else KeyboardType.Text,
            imeAction = if (single) ImeAction.Next else ImeAction.Default,
        ),
        modifier = modifier.testTag(tag),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Images(
    images: List<ReportImage>,
    preparing: Int,
    enabled: Boolean,
    onAdd: () -> Unit,
    onRemove: (Int) -> Unit,
    problem: StringResource?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(stringResource(Res.string.report_images_label))
            Spacer(Modifier.weight(1f))
            Text(
                stringResource(Res.string.report_images_count, images.size, SupportLimits.MAX_IMAGES),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            images.forEachIndexed { i, image -> Thumbnail(image, i + 1, enabled) { onRemove(i) } }
            repeat(preparing) {
                val label = stringResource(Res.string.report_images_preparing)
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
            }
            if (images.size + preparing < SupportLimits.MAX_IMAGES) {
                val add = stringResource(Res.string.report_images_add)
                Surface(
                    onClick = onAdd, enabled = enabled, shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(72.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .testTag("report-add-image"),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(Icons.Outlined.AddPhotoAlternate, null)
                        Text(add, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
            }
        }
        problem?.let {
            Text(
                stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("report-images-problem"),
            )
        }
    }
}

@Composable
private fun Thumbnail(image: ReportImage, number: Int, enabled: Boolean, onRemove: () -> Unit) {
    val bitmap = remember(image) { runCatching { image.bytes.decodeToImageBitmap() }.getOrNull() }
    val description = stringResource(Res.string.report_image_description, number)
    Box(Modifier.size(72.dp).testTag("report-image")) {
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) Image(bitmap, description, contentScale = ContentScale.Crop, modifier = Modifier.size(72.dp))
            else Icon(Icons.Outlined.AddPhotoAlternate, description)
        }
        if (enabled) {
            // a small cross with a finger-sized target around it
            IconButton(onClick = onRemove, modifier = Modifier.align(Alignment.TopEnd).size(36.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, modifier = Modifier.size(22.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.Close, stringResource(Res.string.report_image_remove, number), Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                        )
                    }
                }
            }
        }
    }
}

/** "Details we include": folded, it says what kind of thing goes; open, exactly what. */
@Composable
private fun DetailsCard(details: ReportDetails?) {
    var open by rememberSaveable { mutableStateOf(false) }
    val toggle = stringResource(if (open) Res.string.report_details_hide else Res.string.report_details_show)
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = toggle) { open = !open }
                    .semantics { stateDescription = toggle }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag("report-details-toggle"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Outlined.Info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.report_details_title), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(Res.string.report_details_subtitle),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
            }
            if (open) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("report-details"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (details == null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(stringResource(Res.string.report_details_loading), style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                DetailRow(stringResource(Res.string.report_details_user_agent), details.userAgent)
                                details.metadata.forEach { (k, v) -> DetailRow(detailLabel(k), v, key = k) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, key: String? = null) {
    // one item for a screen reader: "Platform, macos"
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.let { if (key != null) it.testTag("report-detail-$key") else it },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(132.dp))
        Text(value, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun detailLabel(key: String): String = when (key) {
    "app_version" -> stringResource(Res.string.report_details_app_version)
    "platform" -> stringResource(Res.string.report_details_platform)
    "os_version" -> stringResource(Res.string.report_details_os_version)
    "device" -> stringResource(Res.string.report_details_device)
    "locale" -> stringResource(Res.string.report_details_locale)
    "runtime" -> stringResource(Res.string.report_details_runtime)
    "model" -> stringResource(Res.string.report_details_model)
    "backend" -> stringResource(Res.string.report_details_backend)
    "gpu" -> stringResource(Res.string.report_details_gpu)
    "memory_gb" -> stringResource(Res.string.report_details_memory_gb)
    "signed_in" -> stringResource(Res.string.report_details_signed_in)
    "screen" -> stringResource(Res.string.report_details_screen)
    "cavcode_computers" -> stringResource(Res.string.report_details_cavcode_computers)
    else -> key
}

@Composable
private fun Note(text: String, onDismiss: () -> Unit, tag: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(
                text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, stringResource(Res.string.report_notice_dismiss), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun ErrorBanner(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp), modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.WarningAmber, null, Modifier.size(20.dp))
            Text(
                text, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Assertive }.testTag("report-error"),
            )
        }
    }
}

@Composable
private fun SentContent(s: ReportUiState.Sent, compact: Boolean, onOpen: (String) -> Unit, onDone: () -> Unit) {
    Column((if (compact) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).testTag("report-sent")) {
        Header(stringResource(Res.string.report_title), onClose = onDone, closeEnabled = true)
        // full screen on a phone, the message sits in the middle
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = compact)) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = if (compact) maxHeight else 0.dp)
                    .padding(horizontal = 28.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            ) {
                Icon(Icons.Outlined.CheckCircle, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(Res.string.report_sent_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                )
                Text(
                    stringResource(Res.string.report_sent_ticket, s.ticket.reference), style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center, modifier = Modifier.testTag("report-ticket-number"),
                )
                Text(
                    stringResource(Res.string.report_sent_body, s.email),
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("report-sent-body"),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
        ) {
            s.ticket.link?.let { link ->
                OutlinedButton(onClick = { onOpen(link) }, modifier = Modifier.testTag("report-open-ticket")) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.report_sent_open))
                }
            }
            Button(onClick = onDone, modifier = Modifier.testTag("report-done")) { Text(stringResource(Res.string.report_sent_done)) }
        }
    }
}

private fun typeLabel(t: ReportType): StringResource = when (t) {
    ReportType.Bug -> Res.string.report_type_bug
    ReportType.Problem -> Res.string.report_type_problem
    ReportType.Idea -> Res.string.report_type_idea
    ReportType.Question -> Res.string.report_type_question
    ReportType.Feedback -> Res.string.report_type_feedback
}

private fun noticeText(n: ImageNotice): StringResource = when (n) {
    ImageNotice.TooMany -> Res.string.report_notice_too_many
    ImageNotice.Unreadable -> Res.string.report_notice_unreadable
    ImageNotice.TooLarge -> Res.string.report_notice_too_large
}

/** What went wrong, in words; the form is still there in every case. */
@Composable
internal fun errorMessage(e: SupportError): String = when {
    e is SupportError.RateLimited && e.retryAfterSeconds != null && e.retryAfterSeconds > 0 ->
        stringResource(Res.string.report_error_rate_limited_for, ((e.retryAfterSeconds + 59) / 60).toInt())
    else -> stringResource(errorText(e))
}

internal fun errorText(e: SupportError): StringResource = when (e) {
    SupportError.Network -> Res.string.report_error_network
    is SupportError.RateLimited -> Res.string.report_error_rate_limited
    SupportError.Unavailable, SupportError.Unauthorized -> Res.string.report_error_unavailable
    SupportError.SignInRequired -> Res.string.report_error_sign_in
    SupportError.TokenRejected -> Res.string.report_error_token
    SupportError.InvalidEmail -> Res.string.report_error_email
    SupportError.ImagesRejected -> Res.string.report_error_images
    is SupportError.Rejected -> Res.string.report_error_rejected
    is SupportError.Server -> Res.string.report_error_server
}
