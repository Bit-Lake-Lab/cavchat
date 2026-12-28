package com.bitlakelab.cavchat.ui.models

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos

/**
 * How much of a long list is shown. It starts empty, so the window that holds the list opens at
 * once; its first [page] comes in steps of [step] items, a step a frame, and then a page more each
 * time the end of what is loaded comes within [ahead] items of the screen. A list that replaces
 * another on screen starts with [start] items instead, so it is never blank in between.
 */
@Stable
class ListPager(start: Int = 0, private val page: Int = 24, private val step: Int = 2, private val ahead: Int = 12) {
    var loaded by mutableIntStateOf(start)
        private set

    /** Whether more is due with [lastVisible] the last item on screen (-1: none yet) of [total]. */
    fun due(lastVisible: Int, total: Int): Boolean = loaded < total && (loaded < page || lastVisible >= loaded - ahead)

    fun next(total: Int) {
        loaded = (loaded + if (loaded < page) step else page).coerceAtMost(total)
    }
}

/** Loads [pager]'s pages as [state]'s list of [total] items is scrolled, one a frame at most. */
@Composable
fun LoadPages(pager: ListPager, state: LazyListState, total: Int) {
    val size by rememberUpdatedState(total)
    LaunchedEffect(pager, state) {
        snapshotFlow { Triple(state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1, pager.loaded, size) }
            .collect { (last, _, all) ->
                if (pager.due(last, all)) {
                    withFrameNanos {}
                    pager.next(all)
                }
            }
    }
}
