package com.bitlakelab.iagallery.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.tasks.TaskCategory
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.common.SectionHeader

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenTask: (String) -> Unit,
    onOpenModels: () -> Unit,
    onOpenBenchmark: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            GalleryTopBar(
                title = "IA Gallery",
                subtitle = "On-device AI · CAVS Mesh",
                actions = {
                    IconButton(onClick = onOpenModels) { Icon(Icons.Outlined.Inventory2, contentDescription = "Models") }
                    IconButton(onClick = onOpenBenchmark) { Icon(Icons.Outlined.Speed, contentDescription = "Benchmark") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings") }
                },
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 168.dp),
            modifier = Modifier.fillMaxSize().padding(padding).testTag("home"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.engine?.let { e ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    if (e.isDemo) {
                        Banner(
                            "Demo engine: answers are canned, no model runs." +
                                (e.fallbackReason?.let { " ($it)" } ?: ""),
                            kind = BannerKind.Warning, action = "Settings", onAction = onOpenSettings,
                        )
                    } else {
                        Banner("CAVS Mesh ${e.runtimeVersion} · models from ${e.source}")
                    }
                }
            }
            TaskCategory.entries.forEach { category ->
                val tiles = state.tiles.filter { it.task.category == category }
                if (tiles.isEmpty()) return@forEach
                item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(category.label) }
                items(tiles, key = { it.task.id }) { tile -> TaskCard(tile) { onOpenTask(tile.task.id) } }
            }
        }
    }
}

@Composable
private fun TaskCard(tile: TaskTile, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().height(156.dp).clickable(onClick = onClick).testTag("task-${tile.task.id}"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp)) {
            Box(
                Modifier.size(40.dp).background(tile.task.color.copy(alpha = 0.18f), CircleShape),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) { Icon(tile.task.icon, contentDescription = null, tint = tile.task.color) }
            Spacer(Modifier.height(10.dp))
            Text(tile.task.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                tile.task.shortDescription, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (tile.models == 1) "1 model" else "${tile.models} models",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
