package com.bitlakelab.cavchat.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.catalog.DeviceFit
import com.bitlakelab.cavchat.catalog.Product
import com.bitlakelab.cavchat.catalog.formatBytes
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.InstallErrors
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavchat.platform.Os
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.ui.common.Banner
import com.bitlakelab.cavchat.ui.common.BannerKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** The chat's model, in its top bar: opens the [ModelPickerDialog]. */
@Composable
fun ModelPickerButton(host: ModelHost, onClick: () -> Unit) {
    val selected by host.selected.collectAsStateWithLifecycle()
    TextButton(
        onClick = onClick,
        modifier = Modifier.widthIn(max = 320.dp).testTag("model-selector"),
        contentPadding = PaddingValues(start = 12.dp, end = 6.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Text(selected?.displayName ?: "Choose a model", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        Icon(Icons.Outlined.KeyboardArrowDown, "Choose the model", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Every model in one place, as the chat apps pick theirs: search, filters by what a model does,
 * favourites first, and the downloads. A chat model is picked for the chat ([onPick]); a speech
 * model is picked as the dictation or the read-aloud voice. What it lists follows the runtime as
 * it changes, whichever app (this one, CavCode) downloads or removes a model.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelPickerDialog(host: ModelHost, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val manager = koinInject<ModelManager>()
    val catalogRepo = koinInject<CatalogRepository>()
    val settingsRepo = koinInject<SettingsRepository>()
    val desktop = koinInject<Platform>().os == Os.Desktop
    val catalog by catalogRepo.catalog.collectAsStateWithLifecycle()
    // read where it is shown: a download's progress redraws its row, not the whole picker
    val status = manager.status.collectAsStateWithLifecycle()
    val settings by settingsRepo.settings.collectAsStateWithLifecycle()
    val selected by host.selected.collectAsStateWithLifecycle()
    val updates by manager.updates.collectAsStateWithLifecycle()
    val updateSizes by catalogRepo.updateBytes.collectAsStateWithLifecycle()
    val reconverts by manager.reconverts.collectAsStateWithLifecycle()
    val engines = koinInject<EngineManager>()
    val engine by engines.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var filters by remember { mutableStateOf(emptySet<ModelTrait>()) }
    var removing by remember { mutableStateOf<CatalogEntry?>(null) }
    var licenseFor by remember { mutableStateOf<CatalogEntry?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val runtime by manager.runtime.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val startDownload by rememberUpdatedState(rememberDownloadFlow(downloadStarter(manager)))
    val pick by rememberUpdatedState<(String) -> Unit> { onPick(it); onDismiss() }
    val favourites = remember(settings.favoriteModels) { settings.favoriteModels.toSet() }

    fun statusOf(e: CatalogEntry) = status.value[e.id] ?: ModelStatus.NotInstalled
    fun onDevice(e: CatalogEntry) = statusOf(e).let { it is ModelStatus.Installed || it is ModelStatus.Downloading }
    // the same object while the picker is open, so a row is drawn again only when its model changes
    val actions = remember(manager, settingsRepo) {
        RowActions(
            manager, settingsRepo, pick = { pick(it) }, startDownload = { startDownload(it) },
            onLicense = { licenseFor = it }, onRemove = { removing = it },
        )
    }
    fun inUse(e: CatalogEntry) = when {
        ModelTrait.Dictation.of(e) -> settings.asrEngine == e.id
        ModelTrait.ReadAloud.of(e) -> settings.ttsEngine == e.id
        else -> selected?.id == e.id
    }

    val chatModels by host.models.collectAsStateWithLifecycle()
    // the chat models this chat can use, and the speech models; a retired model only while it is
    // on this device (to use or remove it), and those no catalog entry names (to remove them)
    val candidates = remember(chatModels, catalog) {
        (chatModels + catalog.models.filter { !ModelTrait.isChat(it) && (ModelTrait.Dictation.of(it) || ModelTrait.ReadAloud.of(it)) } +
            catalog.models.filter { it.leftover })
            .filter { !it.isSystem && !it.isFileObject }
    }
    val search = remember(candidates) { ModelSearch(candidates) }
    val matching = remember(search, candidates, query, filters) { search.filter(candidates, query, filters) }
    // Where a model sits is decided when it first shows and kept while the picker is open: starring
    // or downloading a model does not move it away from under the pointer. Favourites come first,
    // then what is on this device, then the rest, in the catalog's order within each.
    val placed = remember { HashMap<String, String>() }
    fun sectionOf(e: CatalogEntry): String = placed.getOrPut(e.id) {
        when {
            e.leftover -> ON_DEVICE
            ModelTrait.Dictation.of(e) -> DICTATION
            ModelTrait.ReadAloud.of(e) -> READ_ALOUD
            e.id in settings.favoriteModels -> FAVOURITES
            onDevice(e) -> ON_DEVICE
            else -> AVAILABLE
        }
    }
    // every line of the list, headers and models; the pager says how many of them are shown yet
    val lines by remember(matching) {
        derivedStateOf {
            val bySection = matching.filter { !it.retired || onDevice(it) }.groupBy(::sectionOf)
            buildList {
                for (title in listOf(FAVOURITES, ON_DEVICE, AVAILABLE, DICTATION, READ_ALOUD)) {
                    val list = bySection[title] ?: continue
                    add(PickerLine(title, null))
                    list.forEach { add(PickerLine(title, it)) }
                }
            }
        }
    }
    val listState = rememberLazyListState()
    // a search or a filter starts from the top with as many lines as the screen shows now
    val pager = remember(query, filters) { ListPager(start = Snapshot.withoutReadObservation { listState.layoutInfo.visibleItemsInfo.size }) }
    LoadPages(pager, listState, lines.size)
    LaunchedEffect(pager) { listState.scrollToItem(0) }
    LaunchedEffect(search) { withContext(Dispatchers.Default) { search.warm() } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val compact = maxWidth < 600.dp
            Surface(
                shape = if (compact) RectangleShape else RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp,
                modifier = (if (compact) Modifier.fillMaxSize() else Modifier.widthIn(max = 760.dp).fillMaxWidth(0.92f).fillMaxHeight(0.88f))
                    .testTag("model-picker"),
            ) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Models", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Everything runs on this device." + if (desktop) " Models are shared with CavCode." else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (runtime.links) {
                            TextButton(onClick = { adding = true }, modifier = Modifier.testTag("add-model")) {
                                Icon(Icons.Outlined.Link, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add from a link")
                            }
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.testTag("model-picker-close")) { Icon(Icons.Outlined.Close, "Close") }
                    }
                    engine.failure?.let { why ->
                        Banner(
                            "Models are unavailable: $why.", kind = BannerKind.Warning, action = "Try again", onAction = engines::reopen,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).testTag("picker-runtime-unavailable"),
                        )
                    }
                    if (catalog.offline && engine.failure == null) {
                        // the runtime serves the last good catalog it kept: quiet, nothing to fix here
                        Text(
                            "Showing the model list saved on this device: the latest could not be fetched.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 6.dp).testTag("picker-catalog-offline"),
                        )
                    }
                    SearchBox(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                    // the filters wrap on a wide window and scroll sideways on a phone
                    val chips: @Composable () -> Unit = {
                        ModelTrait.entries.forEach { t ->
                            val on = t in filters
                            FilterChip(
                                selected = on,
                                onClick = { filters = if (on) filters - t else filters + t },
                                label = { Text(t.label) },
                                leadingIcon = { Icon(if (on) Icons.Outlined.Check else t.icon, null, Modifier.size(FilterChipDefaults.IconSize)) },
                                modifier = Modifier.testTag("model-filter-${t.name}"),
                            )
                        }
                    }
                    if (compact) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) { chips() }
                    } else {
                        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
                    }
                    HorizontalDivider(Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("model-list"), state = listState, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                        if (lines.isEmpty()) {
                            item(key = "none") {
                                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        if (catalog.models.isEmpty()) "No models in the catalog yet." else "No models match.",
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (query.isNotBlank() || filters.isNotEmpty()) {
                                        TextButton(onClick = { query = ""; filters = emptySet() }) { Text("Clear search and filters") }
                                    }
                                }
                            }
                        }
                        items(lines.take(pager.loaded), key = { it.key }, contentType = { it.model == null }) { line ->
                            val e = line.model
                            if (e == null) {
                                Text(
                                    line.section, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp),
                                )
                            } else {
                                val state by remember(e.id) { derivedStateOf { statusOf(e) } }
                                ModelRow(
                                    e, state, inUse = inUse(e), favourite = e.id in favourites, update = e.id in updates,
                                    updateBytes = if (e.id in updates) manager.updateBytes(e, updateSizes) else 0L,
                                    reconvert = e.id in reconverts, reconvertBytes = if (e.id in reconverts) manager.reconvertBytes(e) else 0L,
                                    fit = remember(e) { manager.fit(e) }, runtimeTooOld = e.needsNewerRuntime(runtime.importer),
                                    actions = actions,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (adding) AddModelDialog(manager, onUse = actions::use, onDismiss = { adding = false })

    licenseFor?.let { e -> LicenseDialog(e, manager::licenseText) { licenseFor = null } }

    removing?.let { e ->
        val bytes = (statusOf(e) as? ModelStatus.Installed)?.bytesOnDisk?.takeIf { it > 0 } ?: e.sizeBytes
        AlertDialog(
            onDismissRequest = { removing = null },
            icon = { Icon(Icons.Outlined.DeleteOutline, null) },
            title = { Text("Remove ${e.displayName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "This frees ${formatBytes(bytes)} on this device. " +
                            if (e.retired) "It is no longer offered, so it cannot be downloaded again." else "You can download it again at any time.",
                    )
                    if (desktop && e.sharedWithCode) {
                        Text(
                            "CavCode uses this model too: removing it here also removes it from CavCode.",
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("remove-shared-warning"),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { removing = null; scope.launch { manager.delete(e) } }, modifier = Modifier.testTag("remove-confirm")) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** A line of the picker's list: a section's header, or one of its models. */
private data class PickerLine(val section: String, val model: CatalogEntry?) {
    val key: String get() = if (model == null) "h-$section" else "$section-${model.id}"
}

/** What a model's row does. */
@Stable
private class RowActions(
    private val manager: ModelManager,
    private val settings: SettingsRepository,
    private val pick: (String) -> Unit,
    val startDownload: (CatalogEntry) -> Unit,
    val onLicense: (CatalogEntry) -> Unit,
    val onRemove: (CatalogEntry) -> Unit,
) {
    /** A tap on the row: uses an installed model, downloads one that can be. */
    fun open(e: CatalogEntry) {
        when (manager.statusOf(e.id)) {
            is ModelStatus.Installed -> if (!e.leftover) use(e)
            is ModelStatus.Downloading -> Unit
            else -> if (e.downloadable && !manager.needsNewerRuntime(e)) startDownload(e)
        }
    }

    fun use(e: CatalogEntry) {
        when {
            ModelTrait.Dictation.of(e) -> settings.update { it.copy(asrEngine = e.id) }
            ModelTrait.ReadAloud.of(e) -> settings.update { it.copy(ttsEngine = e.id) }
            else -> pick(e.id)
        }
    }

    fun toggleFavourite(e: CatalogEntry) = settings.update { s ->
        s.copy(favoriteModels = if (e.id in s.favoriteModels) s.favoriteModels - e.id else s.favoriteModels + e.id)
    }

    fun cancel(e: CatalogEntry) = manager.cancel(e)
    fun update(e: CatalogEntry) = manager.update(e)
    fun reconvert(e: CatalogEntry) = manager.reconvert(e)
}

private const val FAVOURITES = "Favourites"
private const val ON_DEVICE = "On this device"
private const val AVAILABLE = "Available to download"
private const val DICTATION = "Dictation"
private const val READ_ALOUD = "Read aloud"

@Composable
private fun SearchBox(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = modifier.fillMaxWidth().height(44.dp)) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text("Search models", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(
                    query, onQuery, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().testTag("model-search"),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.Close, "Clear the search", Modifier.size(18.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ModelRow(
    e: CatalogEntry,
    status: ModelStatus,
    inUse: Boolean,
    favourite: Boolean,
    update: Boolean,
    /** What the update downloads, 0 when unknown. */
    updateBytes: Long,
    /** Its copy has to be converted again, downloading its files again: the user starts it. */
    reconvert: Boolean,
    /** What converting it again downloads, 0 when unknown. */
    reconvertBytes: Long,
    fit: DeviceFit.Result,
    /** The runtime is too old to install it: only a newer CavChat can. */
    runtimeTooOld: Boolean,
    actions: RowActions,
) {
    var menu by remember { mutableStateOf(false) }
    val chat = ModelTrait.isChat(e)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .background(if (inUse) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = { actions.open(e) })
            .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
            .testTag("model-${e.id}"),
        verticalAlignment = Alignment.Top,
    ) {
        // a leftover is only there to be removed: nothing to star or to use
        if (e.leftover) Spacer(Modifier.size(40.dp)) else IconButton(onClick = { actions.toggleFavourite(e) }, modifier = Modifier.size(40.dp).testTag("favourite-${e.id}")) {
            Icon(
                if (favourite) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                if (favourite) "Remove ${e.displayName} from favourites" else "Add ${e.displayName} to favourites",
                tint = if (favourite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f).padding(top = 8.dp, start = 2.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(e.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.recommendedFor(Product.CHAT) != null && chat) Tag("Recommended", strong = true)
                if (e.sharedWithCode) Tag("Also in CavCode")
                if (update && status is ModelStatus.Installed) {
                    Tag(
                        // a narrow row wraps the tag, but never inside the size ("651.7 MB")
                        if (updateBytes > 0) "Update · downloads ${formatBytes(updateBytes).nonBreaking()}" else "Update available", strong = true,
                        modifier = Modifier.testTag("update-size-${e.id}"),
                    )
                }
                if (reconvert && status is ModelStatus.Installed) {
                    Tag(reconvertAction(reconvertBytes), strong = true, modifier = Modifier.testTag("reconvert-size-${e.id}"))
                }
                if (e.retired) Tag("No longer offered")
            }
            if (e.description.isNotBlank()) {
                Text(e.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            // size, publisher, licence and fit: on a phone they go on to a second line
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val facts = buildList {
                    val size = (status as? ModelStatus.Installed)?.bytesOnDisk?.takeIf { it > 0 } ?: e.sizeBytes
                    if (size > 0) add(formatBytes(size))
                    if (e.voices.isNotEmpty()) add("${e.voices.size} voices" + e.voices.mapNotNull { it.language }.distinct().take(3).joinToString(", ").let { if (it.isEmpty()) "" else " · $it" })
                    e.sourceName?.let { add("From $it") }
                }
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("facts-${e.id}"))
                if (e.license != null || e.sourceName != null) {
                    Text(
                        licenseLabel(e), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(role = Role.Button, onClick = { actions.onLicense(e) }).testTag("license-${e.id}")
                            .semantics { contentDescription = "Read the licence of ${e.displayName}" },
                    )
                }
                when (fit) {
                    DeviceFit.Result.Fits -> if (status !is ModelStatus.Installed) Text("Fits this device", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    is DeviceFit.Result.TooLittleRam -> Text(
                        "Needs ${fit.needGb.formatGb()} GB of RAM", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { contentDescription = DeviceFit.describe(fit).orEmpty() },
                    )
                    DeviceFit.Result.Unknown -> Unit
                }
            }
            val badges = ModelTrait.badges(e)
            if (badges.isNotEmpty()) {
                // on a phone the chips go on to a second line rather than squeeze each other
                ChipLines(Modifier.testTag("traits-${e.id}")) { badges.forEach { TraitIcon(it) } }
            }
            when (status) {
                is ModelStatus.Downloading -> DownloadProgress(status, Modifier.padding(top = 2.dp).testTag("download-${e.id}"), entry = e)
                is ModelStatus.Failed -> Text(
                    status.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error,
                    maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("failed-${e.id}"),
                )
                else -> if (runtimeTooOld && status !is ModelStatus.Installed) Text(
                    "This model needs a newer version of CavChat. Update CavChat to install it.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("needs-update-${e.id}"),
                )
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            when (status) {
                is ModelStatus.Downloading -> IconButton(onClick = { actions.cancel(e) }, modifier = Modifier.testTag("cancel-${e.id}")) { Icon(Icons.Outlined.Close, "Cancel the download of ${e.displayName}") }
                is ModelStatus.Installed -> {
                    if (update && !runtimeTooOld) {
                        TextButton(
                            onClick = { actions.update(e) },
                            modifier = Modifier.testTag("update-${e.id}").semantics {
                                contentDescription = "Update ${e.displayName}" + if (updateBytes > 0) ", downloads ${formatBytes(updateBytes)}" else ""
                            },
                        ) { Text("Update") }
                    }
                    if (reconvert) {
                        TextButton(
                            onClick = { actions.reconvert(e) },
                            modifier = Modifier.testTag("reconvert-${e.id}").semantics {
                                contentDescription = "Convert ${e.displayName} again" + if (reconvertBytes > 0) ", downloads ${formatBytes(reconvertBytes)}" else ""
                            },
                        ) { Text("Convert again") }
                    }
                    if (e.leftover) {
                        TextButton(onClick = { actions.onRemove(e) }, modifier = Modifier.testTag("remove-leftover-${e.id}")) {
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    } else if (inUse) {
                        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(4.dp))
                            Text("In use", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    } else {
                        FilledTonalButton(onClick = { actions.use(e) }, modifier = Modifier.testTag("use-${e.id}")) {
                            Text(when { ModelTrait.Dictation.of(e) -> "Use for dictation"; ModelTrait.ReadAloud.of(e) -> "Use to read aloud"; else -> "Use" })
                        }
                    }
                    if (!e.leftover) Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("more-${e.id}")) { Icon(Icons.Outlined.MoreVert, "More for ${e.displayName}") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Remove from this device", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; actions.onRemove(e) }, modifier = Modifier.testTag("remove-${e.id}"),
                            )
                        }
                    }
                }
                else -> when {
                    runtimeTooOld || (status as? ModelStatus.Failed)?.action == InstallErrors.Action.UpdateApp ->
                        Text("Update CavChat", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 8.dp))
                    e.downloadable && (status as? ModelStatus.Failed)?.action != InstallErrors.Action.None -> {
                        OutlinedButton(onClick = { actions.startDownload(e) }, contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.testTag("get-${e.id}")) {
                            Icon(Icons.Outlined.CloudDownload, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (status is ModelStatus.Failed) "Retry" else "Download")
                        }
                    }
                    status is ModelStatus.Failed -> Unit
                    else -> Text("Coming soon", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}

/**
 * Chips in lines: each keeps its own width, and one that does not fit starts a new line. (A
 * [FlowRow] measures an item with what is left of the line, so a chip with text in it shrinks
 * there instead of moving down.)
 */
@Composable
private fun ChipLines(modifier: Modifier = Modifier, gap: Dp = 4.dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val space = gap.roundToPx()
        val max = constraints.maxWidth
        val chips = measurables.map { it.measure(Constraints(maxWidth = max)) }
        val lines = mutableListOf(mutableListOf<Placeable>())
        var x = 0
        for (c in chips) {
            if (x > 0 && x + c.width > max) { lines += mutableListOf<Placeable>(); x = 0 }
            lines.last() += c
            x += c.width + space
        }
        val heights = lines.map { l -> l.maxOfOrNull { it.height } ?: 0 }
        val width = lines.maxOf { l -> l.sumOf { it.width } + space * (l.size - 1).coerceAtLeast(0) }.coerceIn(constraints.minWidth, max)
        val height = (heights.sum() + space * (lines.size - 1)).coerceAtLeast(constraints.minHeight)
        layout(width, height) {
            var y = 0
            lines.forEachIndexed { i, l ->
                var cx = 0
                l.forEach { c -> c.place(cx, y + (heights[i] - c.height) / 2); cx += c.width + space }
                y += heights[i] + space
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TraitIcon(t: ModelTrait) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(t.description) } },
        state = rememberTooltipState(),
    ) {
        Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(t.icon, t.label, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                Text(t.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun Tag(text: String, strong: Boolean = false, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = if (strong) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (strong) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
    ) { Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) }
}

/** The text with its spaces made non-breaking, so a line never ends inside it. */
internal fun String.nonBreaking(): String = replace(' ', '\u00A0')

private fun Double.formatGb(): String = if (this % 1.0 == 0.0) toInt().toString() else ((this * 10).toInt() / 10.0).toString()

/** The action that converts an installed model again ([ModelManager.reconvert]), with what it downloads when known. */
internal fun reconvertAction(bytes: Long): String =
    if (bytes > 0) "Convert again · downloads ${formatBytes(bytes).nonBreaking()}" else "Convert again"
