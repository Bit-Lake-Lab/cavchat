package com.bitlakelab.cavchat.ui.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.tools.ToolsSupport
import com.bitlakelab.cavchat.ui.common.EmptyState
import com.bitlakelab.cavchat.ui.common.GalleryTopBar
import com.bitlakelab.cavchat.ui.common.centeredContent

/** A tool on the Tools page: a picture, what it does in a line, and the one thing to do. */
class ToolCard(
    val id: String,
    val title: String,
    val line: String,
    val action: String,
    /** Why it can't be used in this build; null when it can. */
    val unavailable: String? = null,
    val onOpen: () -> Unit,
    val art: @Composable (Modifier) -> Unit,
)

/** Tools: one card per tool. On phones (no [support]) a note that they are on the computer. */
@Composable
fun ToolsScreen(support: ToolsSupport?, onOpenConverter: () -> Unit, onOpenEsp32: () -> Unit, onBack: () -> Unit) {
    Scaffold(topBar = { GalleryTopBar("Tools", onBack = onBack) }) { padding ->
        if (support == null) {
            EmptyState(
                Icons.Outlined.Construction, "Tools are on the computer",
                "The model converter and the ESP32 tools come with CavChat for macOS, Windows and Linux.",
                Modifier.padding(padding),
            )
            return@Scaffold
        }
        val cards = listOf(
            ToolCard(
                "converter", "Model converter",
                "Turn a model from Hugging Face, MLX, GGUF or PyTorch into a CAVS DB model.",
                "Convert a model",
                unavailable = if (support.converter == null) "CAVS Mesh isn't in this build." else null,
                onOpen = onOpenConverter,
            ) { ConverterArt(it) },
            ToolCard(
                "esp32", "ESP32 board",
                "Put CavChat's system and a tiny model on an ESP32 over USB, then watch it write.",
                "Set up a board",
                unavailable = if (support.esp32 == null) "The ESP32 tool isn't in this build." else null,
                onOpen = onOpenEsp32,
            ) { Esp32CardArt(it) },
        )
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Column(Modifier.centeredContent(920.dp).padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text(
                    "Everything that runs beside the chat on this computer.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                ToolGrid(cards)
            }
        }
    }
}

@Composable
private fun ToolGrid(cards: List<ToolCard>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 600.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            cards.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { ToolCardView(it, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ToolCardView(card: ToolCard, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Surface(
        modifier.testTag("tool-${card.id}"),
        shape = MaterialTheme.shapes.large,
        color = c.surfaceContainerLow,
        border = BorderStroke(1.dp, c.outlineVariant),
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().height(168.dp)
                    .background(Brush.verticalGradient(listOf(c.primaryContainer.copy(alpha = 0.55f), c.surfaceContainerLow))),
            ) { card.art(Modifier.fillMaxSize().padding(20.dp)) }
            Column(Modifier.padding(20.dp).heightIn(min = 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(card.title, style = MaterialTheme.typography.titleLarge)
                Text(card.line, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Button(onClick = card.onOpen, enabled = card.unavailable == null, modifier = Modifier.testTag("tool-${card.id}-open")) { Text(card.action) }
                card.unavailable?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
            }
        }
    }
}
