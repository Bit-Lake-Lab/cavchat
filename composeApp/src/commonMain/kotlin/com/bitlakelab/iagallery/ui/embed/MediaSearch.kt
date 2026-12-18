package com.bitlakelab.iagallery.ui.embed

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.feature.chat.ChatRequests
import com.bitlakelab.iagallery.feature.embed.EmbedPrompts
import com.bitlakelab.iagallery.feature.embed.Embedder
import com.bitlakelab.iagallery.feature.embed.EmbeddingIndex
import com.bitlakelab.iagallery.feature.embed.IndexItem
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.PickKind
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.platform.rememberCameraCapture
import com.bitlakelab.iagallery.platform.rememberFilePicker
import com.bitlakelab.iagallery.settings.SettingsRepository
import com.bitlakelab.iagallery.tasks.TaskId
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.EmptyState
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.models.ModelGate
import com.bitlakelab.iagallery.ui.models.ModelSelectorChip
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.TimeSource

/**
 * Gallery's Instant Media Search: photos are embedded once (EmbeddingGemma 2 takes images) and
 * kept in an index on the device; a text query is embedded and the photos are ranked by
 * similarity. A launch with `attach=<photos>` adds them and `prompt=<query>` searches.
 */
class MediaSearchViewModel(
    initialModelId: String?,
    private val embedder: Embedder,
    manager: ModelManager,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    platform: Platform,
    launch: LaunchRequests? = null,
) : ViewModel() {
    val host = ModelHost(listOf(TaskId.SMART_ALBUM), initialModelId, manager, catalog, settings, viewModelScope)
    private val index = EmbeddingIndex(platform.dataDir, "media-search")

    data class State(
        val items: List<IndexItem> = emptyList(),
        val query: String = "",
        /** Scores by item id, for the last search. */
        val scores: Map<String, Float> = emptyMap(),
        val working: String? = null,
        val ms: Long? = null,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State(items = index.items))
    val state: StateFlow<State> = _state.asStateFlow()
    private val thumbs = mutableMapOf<String, ImageBitmap?>()

    init {
        launch?.let { l ->
            val route = l.options.route as? com.bitlakelab.iagallery.Route.Task
            if (route?.taskId == TaskId.SMART_ALBUM) {
                val photos = l.attachments().filter { it.kind == com.bitlakelab.iagallery.ui.chat.PendingAttachment.Kind.Image }
                val query = l.takePrompt(TaskId.SMART_ALBUM)
                if (photos.isNotEmpty() || query != null) viewModelScope.launch {
                    l.catalogReady.first { it }
                    if (l.autoDownload && host.readiness.first { it !is ModelHost.Readiness.NoModel } is ModelHost.Readiness.NeedsDownload) host.prepare()
                    host.readiness.first { it is ModelHost.Readiness.Ready }
                    val known = index.items.map { it.label }.toSet()
                    add(photos.filter { it.name !in known }.map { Triple(it.name, it.mime, it.bytes) })
                    if (query != null) { setQuery(query); search() }
                }
            }
        }
    }

    fun thumb(item: IndexItem): ImageBitmap? = thumbs.getOrPut(item.id) {
        item.file?.let { Files.readBytes(index.file(it)) }?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() }
    }

    fun setQuery(q: String) = _state.update { it.copy(query = q) }

    /** Embeds and keeps the photos: (name, mime, bytes). */
    suspend fun add(photos: List<Triple<String, String, ByteArray>>) {
        val entry = host.selected.value ?: return
        if (photos.isEmpty()) return
        try {
            host.readiness.first { it is ModelHost.Readiness.Ready }
            val added = mutableListOf<IndexItem>()
            photos.forEachIndexed { i, (name, mime, bytes) ->
                _state.update { it.copy(working = "Indexing ${i + 1} of ${photos.size}: $name", error = null) }
                val v = embedder.parts(entry, listOf(Part.Image(bytes, mime))).first()
                val id = Random.nextLong().toULong().toString(16)
                val file = "$id." + (if (mime == "image/png") "png" else if (mime == "image/webp") "webp" else "jpg")
                Files.mkdirs(index.dir)
                Files.writeBytes(index.file(file), bytes)
                added += IndexItem(id, name, file = file, vector = v.toList())
            }
            index.add(entry.model, added)
            _state.update { it.copy(items = index.items, working = null) }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            _state.update { it.copy(working = null, error = Embedder.describe(host.selected.value, t)) }
        }
    }

    fun addPicked(name: String, mime: String, bytes: ByteArray) {
        val m = mime.takeIf { it in setOf("image/png", "image/jpeg", "image/webp") } ?: com.bitlakelab.iagallery.feature.chat.ChatRequests.mimeOf(name)
        viewModelScope.launch { add(listOf(Triple(name, m, bytes))) }
    }

    fun search() {
        val entry = host.selected.value ?: return
        val q = _state.value.query.trim()
        if (q.isEmpty()) { _state.update { it.copy(scores = emptyMap()) }; return }
        viewModelScope.launch {
            try {
                host.readiness.first { it is ModelHost.Readiness.Ready }
                _state.update { it.copy(working = "Embedding the photos with ${entry.displayName}", error = null) }
                index.ensureModel(entry.model) { item ->
                    item.file?.let { Files.readBytes(index.file(it)) }?.let { bytes ->
                        embedder.parts(entry, listOf(Part.Image(bytes, ChatRequests.mimeOf(item.file)))).first()
                    }
                }
                _state.update { it.copy(working = "Searching", items = index.items) }
                val start = TimeSource.Monotonic.markNow()
                val v = embedder.texts(entry, listOf(EmbedPrompts.query(q))).first()
                val hits = index.search(v, limit = index.items.size)
                val ms = start.elapsedNow().inWholeMilliseconds
                println("IAG media search: \"$q\" -> ${hits.take(3).joinToString { "${it.item.label}=${(it.score * 1000).roundToInt() / 1000.0}" }} in $ms ms")
                _state.update { it.copy(scores = hits.associate { h -> h.item.id to h.score }, working = null, ms = ms) }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                _state.update { it.copy(working = null, error = Embedder.describe(host.selected.value, t)) }
            }
        }
    }

    fun remove(item: IndexItem) {
        index.remove { it.id == item.id }
        thumbs.remove(item.id)
        _state.update { it.copy(items = index.items, scores = it.scores - item.id) }
    }

    fun clear() {
        index.clear()
        thumbs.clear()
        _state.update { State() }
    }
}

@Composable
fun MediaSearchScreen(vm: MediaSearchViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val pick = rememberFilePicker(PickKind.Image) { f -> vm.addPicked(f.name, f.mime, f.bytes) }
    val camera = rememberCameraCapture { f -> vm.addPicked(f.name, f.mime, f.bytes) }
    Scaffold(
        topBar = {
            GalleryTopBar(
                "Instant Media Search", onBack = onBack, below = { ModelSelectorChip(vm.host, compact = true) },
                actions = {
                    IconButton(onClick = pick) { Icon(Icons.Outlined.AddPhotoAlternate, "Add a photo") }
                    if (camera != null) IconButton(onClick = camera) { Icon(Icons.Outlined.PhotoCamera, "Take a photo") }
                    if (s.items.isNotEmpty()) IconButton(onClick = vm::clear) { Icon(Icons.Outlined.DeleteSweep, "Clear the index") }
                },
            )
        },
    ) { p ->
        Box(Modifier.fillMaxSize().padding(p).centeredContent()) {
            ModelGate(vm.host, onOpenModels) {
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            s.query, vm::setQuery, placeholder = { Text("Describe a photo: \"a striped animal\"") },
                            singleLine = true, modifier = Modifier.weight(1f),
                        )
                        Button(onClick = vm::search, enabled = s.items.isNotEmpty() && s.working == null) { Icon(Icons.Outlined.Search, null); Text(" Search") }
                    }
                    s.working?.let { w -> LinearProgressIndicator(Modifier.fillMaxWidth()); Text(w, style = MaterialTheme.typography.labelMedium) }
                    s.error?.let { Banner(it, kind = BannerKind.Warning) }
                    s.ms?.takeIf { s.scores.isNotEmpty() }?.let {
                        Text("${s.items.size} photos ranked in $it ms, on this device", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                    if (s.items.isEmpty()) {
                        EmptyState(Icons.Outlined.Search, "No photos yet", "Add photos: each is embedded once and kept on this device; then search them by describing what is in them.") {
                            Button(onClick = pick, modifier = Modifier.padding(top = 12.dp)) { Text("Add a photo") }
                        }
                    } else {
                        val ordered = remember(s.items, s.scores) { if (s.scores.isEmpty()) s.items else s.items.sortedByDescending { s.scores[it.id] ?: -1f } }
                        LazyVerticalGrid(GridCells.Adaptive(120.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(ordered, key = { it.id }) { item ->
                                val rank = ordered.indexOf(item)
                                Box(
                                    Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                                        .then(if (s.scores.isNotEmpty() && rank == 0) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)) else Modifier),
                                ) {
                                    vm.thumb(item)?.let { Image(it, item.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                    s.scores[item.id]?.let { sc ->
                                        Surface(Modifier.align(Alignment.BottomStart).padding(4.dp), shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                                            Text("#${rank + 1} · ${(sc * 100).roundToInt() / 100.0}", Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    IconButton(onClick = { vm.remove(item) }, modifier = Modifier.align(Alignment.TopEnd).size(28.dp)) {
                                        Icon(Icons.Outlined.Close, "Remove", Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
