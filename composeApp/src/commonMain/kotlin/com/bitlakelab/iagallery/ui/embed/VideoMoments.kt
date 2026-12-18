package com.bitlakelab.iagallery.ui.embed

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavs.mesh.ImageDetail
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.feature.embed.EmbedPrompts
import com.bitlakelab.iagallery.feature.embed.Embedder
import com.bitlakelab.iagallery.feature.embed.EmbeddingIndex
import com.bitlakelab.iagallery.feature.embed.Hit
import com.bitlakelab.iagallery.feature.embed.IndexItem
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.PickKind
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.platform.VideoFrames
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

/** Stills of one video next to each other, as one moment; [best] is the closest still. */
data class Moment(val source: String, val startMs: Long, val endMs: Long, val best: Hit)

object Moments {
    /**
     * Joins hits (closest first) into moments: a still within [gapMs] of a moment of the same
     * video widens it when it scores within [margin] of the moment's best (a weaker neighbour is
     * another scene and is left out); the first [limit] moments are kept.
     */
    fun merge(hits: List<Hit>, gapMs: Long = 1500, limit: Int = 5, margin: Float = 0.03f): List<Moment> {
        val out = mutableListOf<Moment>()
        for (h in hits.sortedByDescending { it.score }) {
            val at = h.item.atMs ?: 0
            val source = h.item.source.orEmpty()
            val i = out.indexOfFirst { it.source == source && at >= it.startMs - gapMs && at <= it.endMs + gapMs }
            if (i >= 0) {
                if (h.score >= out[i].best.score - margin) out[i] = out[i].copy(startMs = minOf(out[i].startMs, at), endMs = maxOf(out[i].endMs, at))
            } else if (out.size < limit) {
                out += Moment(source, at, at, h)
            }
        }
        return out
    }
}

/**
 * Gallery's Video Moment Finder: stills are taken from a video (one a second, at most
 * [MAX_FRAMES]), each embedded as a picture; a text query is embedded and the closest stills
 * are the moments. A launch with `attach=<video>` scans it and `prompt=<query>` searches.
 */
class VideoMomentsViewModel(
    initialModelId: String?,
    private val embedder: Embedder,
    private val videos: VideoFrames,
    manager: ModelManager,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    platform: Platform,
    launch: LaunchRequests? = null,
) : ViewModel() {
    val host = ModelHost(listOf(TaskId.VIDEO_MOMENT_FINDER), initialModelId, manager, catalog, settings, viewModelScope)
    private val index = EmbeddingIndex(platform.dataDir, "video-moments")

    data class State(
        val videos: List<String> = emptyList(),
        /** Search within this video only; null for all. */
        val only: String? = null,
        val query: String = "",
        val moments: List<Moment> = emptyList(),
        val working: String? = null,
        val progress: Float? = null,
        val ms: Long? = null,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State(videos = names()))
    val state: StateFlow<State> = _state.asStateFlow()
    private val thumbs = mutableMapOf<String, ImageBitmap?>()

    init {
        launch?.let { l ->
            val route = l.options.route as? com.bitlakelab.iagallery.Route.Task
            if (route?.taskId == TaskId.VIDEO_MOMENT_FINDER) {
                val paths = l.options.values["attach"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val query = l.takePrompt(TaskId.VIDEO_MOMENT_FINDER)
                if (paths.isNotEmpty() || query != null) viewModelScope.launch {
                    l.catalogReady.first { it }
                    if (l.autoDownload && host.readiness.first { it !is ModelHost.Readiness.NoModel } is ModelHost.Readiness.NeedsDownload) host.prepare()
                    host.readiness.first { it is ModelHost.Readiness.Ready }
                    paths.filter { it.substringAfterLast('/') !in names() }.forEach { p ->
                        Files.readBytes(p)?.let { scan(p.substringAfterLast('/'), it) }
                    }
                    if (query != null) { setQuery(query); search() }
                }
            }
        }
    }

    private fun names() = index.items.mapNotNull { it.source }.distinct()

    fun thumb(item: IndexItem): ImageBitmap? = thumbs.getOrPut(item.id) {
        item.file?.let { Files.readBytes(index.file(it)) }?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() }
    }

    fun setQuery(q: String) = _state.update { it.copy(query = q) }
    fun only(name: String?) = _state.update { it.copy(only = name, moments = emptyList()) }

    /** Takes the stills of a video and embeds them. */
    suspend fun scan(name: String, bytes: ByteArray) {
        val entry = host.selected.value ?: return
        try {
            host.readiness.first { it is ModelHost.Readiness.Ready }
            _state.update { it.copy(working = "Reading $name", progress = null, error = null) }
            Files.mkdirs(index.dir)
            val tmp = index.file("incoming-" + Random.nextInt(1_000_000) + "." + name.substringAfterLast('.', "mp4"))
            Files.writeBytes(tmp, bytes)
            val scan = try {
                videos.scan(tmp, everyMs = 1000, maxFrames = MAX_FRAMES, maxSide = 512) { done, all ->
                    _state.update { it.copy(working = "Reading $name: still $done of $all", progress = done / all.toFloat() / 2) }
                }
            } finally {
                Files.delete(tmp)
            }
            if (scan == null) {
                _state.update { it.copy(working = null, error = "This platform cannot read videos here (on a desktop, install ffmpeg).") }
                return
            }
            if (scan.frames.isEmpty()) {
                _state.update { it.copy(working = null, error = "No stills could be read from $name.") }
                return
            }
            val start = TimeSource.Monotonic.markNow()
            val items = scan.frames.mapIndexed { i, f ->
                _state.update { it.copy(working = "Embedding $name: still ${i + 1} of ${scan.frames.size}", progress = 0.5f + (i + 1) / scan.frames.size.toFloat() / 2) }
                val v = embedder.parts(entry, listOf(Part.Image(f.jpeg, "image/jpeg", ImageDetail.Low))).first()
                val id = Random.nextLong().toULong().toString(16)
                Files.writeBytes(index.file("$id.jpg"), f.jpeg)
                IndexItem(id, "$name ${clock(f.atMs)}", file = "$id.jpg", atMs = f.atMs, source = name, vector = v.toList())
            }
            println("IAG video moments: $name, ${scan.durationMs} ms, ${items.size} stills embedded in ${start.elapsedNow().inWholeMilliseconds} ms")
            index.remove { it.source == name }
            index.add(entry.model, items)
            _state.update { it.copy(videos = names(), working = null, progress = null) }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            _state.update { it.copy(working = null, progress = null, error = Embedder.describe(host.selected.value, t)) }
        }
    }

    fun addPicked(name: String, bytes: ByteArray) {
        viewModelScope.launch { scan(name, bytes) }
    }

    fun search() {
        val entry = host.selected.value ?: return
        val q = _state.value.query.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            try {
                host.readiness.first { it is ModelHost.Readiness.Ready }
                _state.update { it.copy(working = "Embedding the stills with ${entry.displayName}", error = null) }
                index.ensureModel(entry.model) { item ->
                    item.file?.let { Files.readBytes(index.file(it)) }?.let { bytes ->
                        embedder.parts(entry, listOf(Part.Image(bytes, "image/jpeg", ImageDetail.Low))).first()
                    }
                }
                _state.update { it.copy(working = "Searching", videos = names()) }
                val start = TimeSource.Monotonic.markNow()
                val v = embedder.texts(entry, listOf(EmbedPrompts.query(q))).first()
                val only = _state.value.only
                val hits = index.search(v, limit = 40) { only == null || it.source == only }
                val moments = Moments.merge(hits)
                val ms = start.elapsedNow().inWholeMilliseconds
                println("IAG video moments: \"$q\" -> ${moments.take(3).joinToString { "${it.source} ${clock(it.startMs)}-${clock(it.endMs)}=${(it.best.score * 1000).roundToInt() / 1000.0}" }} in $ms ms")
                _state.update { it.copy(moments = moments, working = null, ms = ms) }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                _state.update { it.copy(working = null, error = Embedder.describe(host.selected.value, t)) }
            }
        }
    }

    fun clear() {
        index.clear()
        thumbs.clear()
        _state.update { State() }
    }

    companion object {
        const val MAX_FRAMES = 120
        fun clock(ms: Long): String {
            val s = ms / 1000
            return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
        }
    }
}

@Composable
fun VideoMomentsScreen(vm: VideoMomentsViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val pick = rememberFilePicker(PickKind.Video) { f -> vm.addPicked(f.name, f.bytes) }
    Scaffold(
        topBar = {
            GalleryTopBar(
                "Video Moment Finder", onBack = onBack, below = { ModelSelectorChip(vm.host, compact = true) },
                actions = {
                    IconButton(onClick = pick) { Icon(Icons.Outlined.VideoLibrary, "Add a video") }
                    if (s.videos.isNotEmpty()) IconButton(onClick = vm::clear) { Icon(Icons.Outlined.DeleteSweep, "Clear the videos") }
                },
            )
        },
    ) { p ->
        Box(Modifier.fillMaxSize().padding(p).centeredContent()) {
            ModelGate(vm.host, onOpenModels) {
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            s.query, vm::setQuery, placeholder = { Text("Describe the moment: \"a penguin\"") },
                            singleLine = true, modifier = Modifier.weight(1f),
                        )
                        Button(onClick = vm::search, enabled = s.videos.isNotEmpty() && s.working == null) { Icon(Icons.Outlined.Search, null); Text(" Find") }
                    }
                    if (s.videos.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item { FilterChip(selected = s.only == null, onClick = { vm.only(null) }, label = { Text("All videos") }) }
                            items(s.videos) { v -> FilterChip(selected = s.only == v, onClick = { vm.only(v) }, label = { Text(v) }) }
                        }
                    } else if (s.videos.size == 1) {
                        Text("Video: ${s.videos.first()}", style = MaterialTheme.typography.labelMedium)
                    }
                    s.working?.let { w ->
                        s.progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(w, style = MaterialTheme.typography.labelMedium)
                    }
                    s.error?.let { Banner(it, kind = BannerKind.Warning) }
                    when {
                        s.videos.isEmpty() && s.working == null -> EmptyState(
                            Icons.Outlined.VideoLibrary, "No videos yet",
                            "Add a video: a still is taken every second and embedded on this device. Then describe a moment to find it.",
                        ) { Button(onClick = pick, modifier = Modifier.padding(top = 12.dp)) { Text("Add a video") } }
                        s.moments.isNotEmpty() -> {
                            s.ms?.let { Text("Found in $it ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(s.moments, key = { it.best.item.id }) { m ->
                                    val h = m.best
                                    val first = m == s.moments.first()
                                    Card(Modifier.fillMaxWidth()) {
                                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.width(160.dp).height(90.dp).clip(RoundedCornerShape(8.dp))) {
                                                vm.thumb(h.item)?.let { Image(it, h.item.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                            }
                                            Column(Modifier.padding(start = 12.dp)) {
                                                Text(
                                                    VideoMomentsViewModel.clock(m.startMs) + if (m.endMs > m.startMs) "–" + VideoMomentsViewModel.clock(m.endMs + 1000) else "", style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = if (first) FontWeight.SemiBold else null,
                                                    color = if (first) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                )
                                                Text(h.item.source.orEmpty(), style = MaterialTheme.typography.bodySmall)
                                                Text("similarity ${(h.score * 1000).roundToInt() / 1000.0}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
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
    }
}
