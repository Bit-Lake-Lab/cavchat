package com.bitlakelab.cavchat.platform.webview

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics

/**
 * Whether the app draws something over a page. Compose gives every popup and dialog of a window
 * its own semantics owner, after those it opened over: the ones after the page's are above it.
 */
internal object Overlays {
    private val PageId = SemanticsPropertyKey<Int>("WebPageId")

    /** Marks the node a page is placed by. */
    fun mark(id: Int): Modifier = Modifier.semantics { this[PageId] = id }

    /** Whether an owner above page [id]'s covers [visible]: any dialog (its scrim takes the window), or a popup that reaches it. */
    fun cover(owners: List<SemanticsOwner>, id: Int, visible: Rect): Boolean {
        if (owners.size < 2) return false
        val own = owners.indexOfFirst { it.unmergedRootSemanticsNode.has(id) }
        return owners.drop(own + 1).any { covers(it.unmergedRootSemanticsNode, visible) }
    }

    private fun SemanticsNode.has(id: Int): Boolean = config.getOrNull(PageId) == id || children.any { it.has(id) }

    private fun covers(root: SemanticsNode, visible: Rect): Boolean {
        val layer = listOf(root) + root.children
        if (layer.any { SemanticsProperties.IsDialog in it.config }) return true
        // these two take the whole window: what the popup shows is inside them
        return layer.last().children.any { it.boundsInWindow.inflate(EDGE).overlaps(visible) }
    }

    /** A menu's own margin, which none of its items covers, in pixels. */
    private const val EDGE = 16f
}
