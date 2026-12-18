package com.bitlakelab.iagallery.ui.scrapbook

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavs.mesh.Brush
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Point
import com.bitlakelab.cavs.mesh.Stroke
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.feature.scrapbook.Cutouts
import com.bitlakelab.iagallery.feature.scrapbook.ScrapPhoto
import com.bitlakelab.iagallery.feature.scrapbook.ScrapbookStore
import com.bitlakelab.iagallery.feature.scrapbook.Sticker
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.settings.SettingsRepository
import com.bitlakelab.iagallery.tasks.TaskId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.random.Random
import kotlin.time.TimeSource

/**
 * Gallery's Scrapbook: Magic touch (the interactive segmenter, the runtime's `segment`) cuts an
 * object out of a photo where it is tapped or brushed, and the cutouts are arranged on a page.
 * A launch with `attach=<photo>` opens the photo; `points=x,y[;x,y]` taps it (normalized) and
 * `cutout=1` cuts the result out, for scripts.
 */
class ScrapbookViewModel(
    initialModelId: String?,
    private val engines: EngineManager,
    manager: ModelManager,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    private val store: ScrapbookStore,
    private val launch: LaunchRequests? = null,
) : ViewModel() {
    val host = ModelHost(listOf(TaskId.MP_SCRAPBOOK), initialModelId, manager, catalog, settings, viewModelScope)

    /** A photo being cut: its strokes and the last mask. */
    class Editor(
        val photo: ScrapPhoto,
        val image: ImageBitmap,
        val strokes: List<Stroke> = emptyList(),
        val overlay: ImageBitmap? = null,
        val mask: com.bitlakelab.cavs.mesh.Mask? = null,
        val coverage: Float = 0f,
        val ms: Long? = null,
        val busy: Boolean = false,
    )

    data class State(
        val editor: Editor? = null,
        val brush: Brush = Brush.Positive,
        val stickers: List<Sticker> = emptyList(),
        val selected: String? = null,
        val message: String? = null,
    )

    private val _state = MutableStateFlow(State(stickers = store.load().stickers))
    val state: StateFlow<State> = _state.asStateFlow()
    private val bitmaps = mutableMapOf<String, ImageBitmap>()
    private var job: Job? = null

    init {
        launch?.let { l ->
            val photo = l.options.values["attach"]?.let { l.attachments().firstOrNull() }
            if (photo != null && l.options.route.let { it is com.bitlakelab.iagallery.Route.Task && it.taskId == TaskId.MP_SCRAPBOOK }) {
                open(photo.bytes)
                val points = l.options.values["points"].orEmpty().split(';').mapNotNull { p ->
                    val xy = p.split(',').mapNotNull { it.trim().toFloatOrNull() }
                    if (xy.size == 2) Point(xy[0], xy[1]) else null
                }
                if (points.isNotEmpty()) viewModelScope.launch {
                    l.catalogReady.first { it }
                    if (l.autoDownload && host.readiness.first { it !is ModelHost.Readiness.NoModel } is ModelHost.Readiness.NeedsDownload) host.prepare()
                    host.readiness.first { it is ModelHost.Readiness.Ready }
                    _state.first { it.editor != null }
                    points.forEach { tap(it) }
                    job?.join()
                    if (l.options.values["cutout"] in setOf("1", "true")) cutOut()
                }
            }
        }
    }

    fun bitmap(s: Sticker): ImageBitmap? = bitmaps.getOrPut(s.file) {
        com.bitlakelab.iagallery.platform.Files.readBytes(store.path(s.file))?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() }
            ?: return null
    }

    fun open(bytes: ByteArray) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) {
                runCatching {
                    val bmp = bytes.decodeToImageBitmap()
                    val photo = ScrapPhoto.from(bmp)
                    photo to photo.png.decodeToImageBitmap()
                }
            }
            r.onSuccess { (photo, image) -> _state.update { it.copy(editor = Editor(photo, image), message = null) } }
                .onFailure { _state.update { it.copy(message = "This image could not be read.") } }
        }
    }

    fun close() {
        job?.cancel()
        _state.update { it.copy(editor = null) }
    }

    fun setBrush(b: Brush) = _state.update { it.copy(brush = b) }

    fun tap(p: Point) = add(Stroke(listOf(p), _state.value.brush))

    fun stroke(points: List<Point>) {
        if (points.size < 2) points.firstOrNull()?.let(::tap) else add(Stroke(points, _state.value.brush))
    }

    fun undo() {
        val e = _state.value.editor ?: return
        if (e.strokes.isEmpty()) return
        segment(e.strokes.dropLast(1))
    }

    fun clear() {
        job?.cancel()
        _state.update { s -> s.copy(editor = s.editor?.let { Editor(it.photo, it.image) }) }
    }

    private fun add(s: Stroke) {
        val e = _state.value.editor ?: return
        segment(e.strokes + s)
    }

    private fun segment(strokes: List<Stroke>) {
        val e = _state.value.editor ?: return
        val entry = host.selected.value ?: return
        job?.cancel()
        _state.update { it.copy(editor = Editor(e.photo, e.image, strokes, e.overlay, e.mask, e.coverage, e.ms, busy = strokes.isNotEmpty()), message = null) }
        if (strokes.isEmpty()) {
            _state.update { s -> s.copy(editor = Editor(e.photo, e.image)) }
            return
        }
        job = viewModelScope.launch {
            try {
                host.readiness.first { it is ModelHost.Readiness.Ready }
                val image = Part.Image(e.photo.png, "image/png")
                val start = TimeSource.Monotonic.markNow()
                // taps alone use the point prompt; brushes and lassos the stroke prompt
                val taps = strokes.all { it.points.size == 1 && it.brush == Brush.Positive }
                val mask = if (taps) engines.client.segment(entry.model, image, strokes.map { it.points.first() })
                else engines.client.segmentStrokes(entry.model, image, strokes)
                val ms = start.elapsedNow().inWholeMilliseconds
                val (overlay, coverage) = withContext(Dispatchers.Default) {
                    Cutouts.overlay(mask, e.photo.width, e.photo.height).decodeToImageBitmap() to Cutouts.coverage(mask)
                }
                println("IAG scrapbook: ${entry.model} ${strokes.size} strokes, mask ${mask.width}x${mask.height}, ${(coverage * 100).toInt()}% in $ms ms")
                _state.update { s -> s.copy(editor = Editor(e.photo, e.image, strokes, overlay, mask, coverage, ms)) }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                _state.update { s ->
                    s.copy(editor = s.editor?.let { Editor(it.photo, it.image, strokes, it.overlay, it.mask, it.coverage, it.ms) }, message = ModelManager.describe(t))
                }
            }
        }
    }

    /** Cuts the masked object out and puts it on the page. */
    fun cutOut() {
        val e = _state.value.editor ?: return
        val mask = e.mask ?: return
        viewModelScope.launch {
            val cut = withContext(Dispatchers.Default) { Cutouts.cut(e.photo, mask) }
            if (cut == null) {
                _state.update { it.copy(message = "Nothing is selected: tap or brush over an object.") }
                return@launch
            }
            val id = Random.nextLong().toULong().toString(16)
            val file = withContext(Dispatchers.Default) { store.saveCutout(id, cut) }
            val n = _state.value.stickers.size
            val sticker = Sticker(
                id, file, x = 0.3f + 0.4f * ((n * 37) % 10) / 10f, y = 0.3f + 0.4f * ((n * 53) % 10) / 10f,
                widthShare = 0.4f, aspect = cut.width.toFloat() / cut.height,
            )
            update { it + sticker }
            _state.update { it.copy(editor = null, selected = id) }
        }
    }

    fun select(id: String?) = _state.update { it.copy(selected = id) }

    fun move(id: String, dx: Float, dy: Float, zoom: Float = 1f) = update { list ->
        list.map { s ->
            if (s.id != id) s else s.copy(
                x = (s.x + dx).coerceIn(0f, 1f), y = (s.y + dy).coerceIn(0f, 1f),
                widthShare = (s.widthShare * zoom).coerceIn(0.1f, 1.2f),
            )
        }
    }

    fun bringToFront(id: String) = update { list -> list.filter { it.id != id } + list.filter { it.id == id } }

    fun remove(id: String) {
        val s = _state.value.stickers.firstOrNull { it.id == id } ?: return
        update { list -> list.filter { it.id != id } }
        store.delete(s.file)
        bitmaps.remove(s.file)
    }

    fun clearPage() {
        _state.value.stickers.forEach { store.delete(it.file) }
        bitmaps.clear()
        update { emptyList() }
    }

    private fun update(f: (List<Sticker>) -> List<Sticker>) {
        val next = f(_state.value.stickers)
        _state.update { it.copy(stickers = next) }
        store.save(com.bitlakelab.iagallery.feature.scrapbook.ScrapPage(next))
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
