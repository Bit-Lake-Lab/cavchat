package com.bitlakelab.iagallery.ui.garden

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.feature.garden.GardenItem
import com.bitlakelab.iagallery.feature.garden.Plot
import com.bitlakelab.iagallery.feature.garden.Seed
import com.bitlakelab.iagallery.feature.garden.TinyGarden
import com.bitlakelab.iagallery.ui.chat.ChatExtras
import com.bitlakelab.iagallery.ui.chat.ChatScreen
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun TinyGardenScreen(vm: TinyGardenViewModel, onBack: () -> Unit, onOpenModels: () -> Unit) {
    ChatScreen(
        vm, onBack, onOpenModels,
        extras = ChatExtras(agentName = "Gardener", header = { GardenBoard(vm.garden) }),
    )
}

/** The garden: nine plots, the inventory and the goals; tapping plays by hand, as in Gallery's game. */
@Composable
fun GardenBoard(garden: TinyGarden, modifier: Modifier = Modifier) {
    val s by garden.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF7CB342)).padding(6.dp).testTag("garden"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (row in 0 until 3) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (col in 0 until 3) {
                        val n = row * 3 + col + 1
                        PlotTile(n, s.plots[n - 1], Modifier.weight(1f).fillMaxSize()) {
                            scope.launch { garden.use(s.selected, listOf(n)) }
                        }
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            GardenItem.entries.forEach { item ->
                val locked = item.seed != null && item.seed !in s.unlocked
                FilterChip(
                    selected = s.selected == item, onClick = { garden.select(item) },
                    label = { Text(item.label, style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = if (locked) ({ Icon(Icons.Outlined.Lock, "locked", Modifier.size(14.dp)) }) else null,
                )
            }
        }
        Text(
            TinyGarden.GOALS.entries.joinToString(" · ") { (seed, goal) -> "${plural(seed)} ${s.harvested[seed] ?: 0}/$goal" },
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        s.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center) }
    }
}

private fun plural(seed: Seed) = when (seed) {
    Seed.Sunflower -> "Sunflowers"; Seed.Daisy -> "Daisies"; Seed.Rose -> "Roses"; Seed.Secret -> "Secret"
}

@Composable
private fun PlotTile(n: Int, plot: Plot, modifier: Modifier, onTap: () -> Unit) {
    val soil = if (plot.watered) Color(0xFF5D4037) else Color(0xFF8D6E63)
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(soil).border(1.dp, Color(0x33000000), RoundedCornerShape(8.dp)).clickable(onClick = onTap),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) { drawPlant(plot) }
        Text("$n", style = MaterialTheme.typography.labelSmall, color = Color(0xCCFFFFFF), modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
    }
}

private fun DrawScope.drawPlant(plot: Plot) {
    val seed = plot.seed ?: return
    val c = Offset(size.width / 2, size.height / 2)
    val unit = size.minDimension / 10
    when (plot.stage) {
        0 -> drawCircle(Color(0xFF3E2723), radius = unit * 0.9f, center = c.copy(y = c.y + unit * 2))
        1 -> {
            drawLine(Color(0xFF2E7D32), c.copy(y = c.y + unit * 3), c.copy(y = c.y - unit), strokeWidth = unit * 0.6f)
            drawCircle(Color(0xFF43A047), radius = unit * 1.2f, center = Offset(c.x - unit * 1.2f, c.y))
            drawCircle(Color(0xFF43A047), radius = unit * 1.2f, center = Offset(c.x + unit * 1.2f, c.y - unit * 0.6f))
        }
        else -> {
            drawLine(Color(0xFF2E7D32), c.copy(y = c.y + unit * 4), c.copy(y = c.y), strokeWidth = unit * 0.6f)
            val (petal, heart) = when (seed) {
                Seed.Sunflower -> Color(0xFFFFC107) to Color(0xFF6D4C41)
                Seed.Daisy -> Color.White to Color(0xFFFFD54F)
                Seed.Rose -> Color(0xFFE53935) to Color(0xFFB71C1C)
                Seed.Secret -> Color(0xFF42A5F5) to Color(0xFFAB47BC)
            }
            val center = c.copy(y = c.y - unit * 1.2f)
            val petals = if (seed == Seed.Rose) 5 else 8
            for (i in 0 until petals) {
                val a = 2 * PI * i / petals
                drawCircle(
                    if (seed == Seed.Secret) listOf(Color(0xFF42A5F5), Color(0xFF66BB6A), Color(0xFFFFCA28), Color(0xFFEF5350))[i % 4] else petal,
                    radius = unit * 1.3f, center = Offset(center.x + (cos(a) * unit * 2).toFloat(), center.y + (sin(a) * unit * 2).toFloat()),
                )
            }
            drawCircle(heart, radius = unit * 1.3f, center = center)
            if (seed == Seed.Rose) drawCircle(Color(0xFF8E0000), radius = unit * 0.9f, center = center, style = Stroke(unit * 0.3f))
        }
    }
}
