package com.bitlakelab.iagallery.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitlakelab.iagallery.Route
import com.bitlakelab.iagallery.ui.common.Banner
import com.bitlakelab.iagallery.ui.common.BannerKind
import com.bitlakelab.iagallery.ui.common.GalleryTopBar
import com.bitlakelab.iagallery.ui.shell.ExploreItem
import com.bitlakelab.iagallery.ui.shell.ExploreItems

/** Every tool of the app as cards, grouped; the sidebar lists the same ones. */
@Composable
fun ExploreScreen(vm: HomeViewModel, onOpen: (Route) -> Unit, onOpenSettings: () -> Unit, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val counts = state.tiles.associate { it.task.id to it.models }
    Scaffold(topBar = { GalleryTopBar("Explore", onBack = onBack) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 240.dp),
                modifier = Modifier.widthIn(max = 1040.dp).fillMaxSize().testTag("explore"),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(bottom = 4.dp)) {
                        Text("Tools that run on this device", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Each one uses a model from the catalog, downloaded once and run by the CAVS Mesh runtime.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                state.engine?.let { e ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        if (e.isDemo) {
                            Banner(
                                "Demo engine: answers are canned, no model runs." + (e.fallbackReason?.let { " ($it)" } ?: ""),
                                kind = BannerKind.Warning, action = "Settings", onAction = onOpenSettings,
                            )
                        } else {
                            Banner("CAVS Mesh ${e.runtimeVersion} · models from ${e.source}")
                        }
                    }
                }
                ExploreItems.sidebar.groupBy { it.group }.forEach { (group, tools) ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            group, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    items(tools, key = { it.id }) { t -> ToolCard(t, counts[t.id]) { onOpen(t.route) } }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(t: ExploreItem, models: Int?, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().heightIn(min = 92.dp).testTag("task-${t.id}"),
    ) {
        Row(Modifier.padding(16.dp)) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(10.dp), modifier = Modifier.size(36.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(t.icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }
            }
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(t.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    t.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (models != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (models == 1) "1 model" else "$models models",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}
