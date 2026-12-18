package com.bitlakelab.iagallery.feature.chat

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One heading of the chat history and the conversations under it. */
data class HistoryGroup(val label: String, val items: List<ConversationSummary>)

object HistoryGroups {
    /**
     * Pinned first, then by the last change: Today, Yesterday, Previous 7 days, Previous 30 days,
     * then one group per month ("November 2026"). Newest first inside each group.
     */
    fun group(items: List<ConversationSummary>, nowMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): List<HistoryGroup> {
        val today = date(nowMs, zone)
        val groups = linkedMapOf<String, MutableList<ConversationSummary>>()
        val (pinned, rest) = items.sortedByDescending { it.updatedAt }.partition { it.pinned }
        if (pinned.isNotEmpty()) groups["Pinned"] = pinned.toMutableList()
        for (c in rest) {
            val d = date(c.updatedAt, zone)
            val days = d.daysUntil(today)
            val label = when {
                days <= 0 -> "Today"
                days == 1 -> "Yesterday"
                days <= 7 -> "Previous 7 days"
                days <= 30 -> "Previous 30 days"
                else -> monthLabel(d)
            }
            groups.getOrPut(label) { mutableListOf() }.add(c)
        }
        return groups.map { (k, v) -> HistoryGroup(k, v) }
    }

    /** Conversations whose title or text holds every word of [query] (any case). */
    fun search(items: List<ConversationSummary>, query: String): List<ConversationSummary> {
        val words = query.lowercase().split(' ', '\t', '\n').filter { it.isNotBlank() }
        if (words.isEmpty()) return items
        return items.filter { c ->
            val text = c.searchText.ifEmpty { c.title.lowercase() }
            words.all { w -> w in text || w in c.title.lowercase() }
        }
    }

    private fun date(ms: Long, zone: TimeZone): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).date

    fun monthLabel(d: LocalDate): String = d.month.name.lowercase().replaceFirstChar { it.uppercase() } + " " + d.year
}
