package com.bitlakelab.iagallery.ui.scrapbook

import com.bitlakelab.iagallery.ui.common.centeredContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.cavs.mesh.Brush
import com.bitlakelab.cavs.mesh.Point
import com.bitlakelab.iagallery.platform.PickKind
import com.bitlakelab.iagallery.platform.rememberCameraCapture
import com.bitlakelab.iagallery.platform.rememberFilePicker
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.EmptyState
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.models.ModelGate
import com.bitlakelab.iagallery.ui.models.ModelSelectorChip
import kotlin.math.roundToInt

@Composable
fun ScrapbookScreen(vm: ScrapbookViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val pick = rememberFilePicker(PickKind.Image) { f -> vm.open(f.bytes) }
    val camera = rememberCameraCapture { f -> vm.open(f.bytes) }
    Scaffold(
        topBar = {
            GalleryTopBar(
                "Scrapbook", onBack = if (state.editor != null) vm::close else onBack,
                below = { ModelSelectorChip(vm.host, compact = true) },
                actions = {
                    if (state.editor == null) {
                        IconButton(onClick = pick) { Icon(Icons.Outlined.AddPhotoAlternate, "Add a photo") }
                        if (camera != null) IconButton(onClick = camera) { Icon(Icons.Outlined.PhotoCamera, "Take a photo") }
                        if (state.stickers.isNotEmpty()) IconButton(onClick = vm::clearPage) { Icon(Icons.Outlined.DeleteSweep, "Clear the page") }
                    }
                },
            )
        },
    ) { p ->
        Box(Modifier.fillMaxSize().padding(p).centeredContent()) {
            ModelGate(vm.host, onOpenModels) {
                Column(Modifier.fillMaxSize()) {
                    state.message?.let { m ->
                        Banner(m, kind = BannerKind.Warning, action = "Dismiss", onAction = vm::dismissMessage, modifier = Modifier.padding(12.dp))
                    }
                    val editor = state.editor
                    if (editor != null) Editor(vm, editor, state.brush) else Page(vm, state, pick)
                }
            }
        }
    }
}

@Composable
private fun Editor(vm: ScrapbookViewModel, e: ScrapbookViewModel.Editor, brush: Brush) {
    val drawing = remember(e.photo) { mutableStateListOf<Offset>() }
    Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Tap the object to cut out, or brush over it. Exclude takes parts away; Lasso circles it.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Brush.Positive to "Include", Brush.Negative to "Exclude", Brush.Lasso to "Lasso").forEach { (b, label) ->
                FilterChip(selected = brush == b, onClick = { vm.setBrush(b) }, label = { Text(label) })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.aspectRatio(e.photo.width.toFloat() / e.photo.height).clip(RoundedCornerShape(8.dp))
                    .pointerInput(e.photo) {
                        detectTapGestures { o -> vm.tap(Point(o.x / size.width, o.y / size.height)) }
                    }
                    .pointerInput(e.photo) {
                        detectDragGestures(
                            onDragStart = { o -> drawing.clear(); drawing.add(o) },
                            onDrag = { c, _ -> drawing.add(c.position) },
                            onDragEnd = {
                                val pts = drawing.map { Point((it.x / size.width).coerceIn(0f, 1f), (it.y / size.height).coerceIn(0f, 1f)) }
                                drawing.clear()
                                vm.stroke(pts)
                            },
                        )
                    },
            ) {
                Image(e.image, "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                e.overlay?.let { Image(it, "Selection", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    fun path(points: List<Offset>) = Path().apply {
                        points.firstOrNull()?.let { moveTo(it.x, it.y) }
                        points.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    e.strokes.forEach { s ->
                        val pts = s.points.map { Offset(it.x * size.width, it.y * size.height) }
                        val color = when (s.brush) {
                            Brush.Positive -> Color(0xFF00E676)
                            Brush.Negative -> Color(0xFFFF1744)
                            Brush.Lasso -> Color(0xFFFFEA00)
                        }
                        if (pts.size == 1) drawCircle(color, 10f, pts[0]) else drawPath(path(pts), color, style = DrawStroke(width = 6f))
                    }
                    if (drawing.size > 1) drawPath(path(drawing), Color.White, style = DrawStroke(width = 6f))
                }
            }
        }
        if (e.busy) LinearProgressIndicator(Modifier.fillMaxWidth().widthIn(max = 600.dp))
        e.ms?.let {
            Text(
                "Magic touch: ${(e.coverage * 100).roundToInt()}% of the photo, $it ms",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = vm::undo, enabled = e.strokes.isNotEmpty() && !e.busy) {
                Icon(Icons.AutoMirrored.Outlined.Undo, null); Text(" Undo")
            }
            OutlinedButton(onClick = vm::clear, enabled = e.strokes.isNotEmpty()) { Text("Clear") }
            Button(onClick = vm::cutOut, enabled = e.mask != null && e.coverage > 0f && !e.busy) {
                Icon(Icons.Outlined.ContentCut, null); Text(" Cut out")
            }
        }
    }
}

@Composable
private fun Page(vm: ScrapbookViewModel, state: ScrapbookViewModel.State, pick: () -> Unit) {
    if (state.stickers.isEmpty()) {
        EmptyState(Icons.Outlined.ContentCut, "An empty page", "Add a photo, tap an object in it, and cut it out to put it here.") {
            Button(onClick = pick, modifier = Modifier.padding(top = 12.dp)) { Text("Add a photo") }
        }
        return
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().padding(12.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFF8E7))
            .pointerInput(Unit) { detectTapGestures { vm.select(null) } },
    ) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        state.stickers.forEach { s ->
            val bmp = vm.bitmap(s) ?: return@forEach
            val stickerW = wPx * s.widthShare
            val stickerH = stickerW / s.aspect
            val selected = state.selected == s.id
            Box(
                Modifier
                    .offset { IntOffset((s.x * wPx - stickerW / 2).roundToInt(), (s.y * hPx - stickerH / 2).roundToInt()) }
                    .size(with(density) { stickerW.toDp() }, with(density) { stickerH.toDp() })
                    .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)) else Modifier)
                    .pointerInput(s.id) {
                        detectTapGestures { vm.select(s.id); vm.bringToFront(s.id) }
                    }
                    .pointerInput(s.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            vm.select(s.id)
                            vm.move(s.id, pan.x / wPx, pan.y / hPx, zoom)
                        }
                    },
            ) {
                Image(bmp, "Cutout", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                if (selected) {
                    Row(Modifier.align(Alignment.TopEnd)) {
                        SmallFloatingActionButton(onClick = { vm.move(s.id, 0f, 0f, 1.2f) }) { Text("+") }
                        SmallFloatingActionButton(onClick = { vm.move(s.id, 0f, 0f, 1 / 1.2f) }) { Text("−") }
                        SmallFloatingActionButton(onClick = { vm.remove(s.id) }) { Icon(Icons.Outlined.Delete, "Remove") }
                    }
                }
            }
        }
        Surface(
            Modifier.align(Alignment.BottomCenter).padding(8.dp), shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        ) {
            Text(
                "Drag a cutout to move it, pinch (or + and −) to resize it.",
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
