package com.bitlakelab.iagallery.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.ui.graphics.vector.ImageVector
import com.bitlakelab.iagallery.Route
import com.bitlakelab.iagallery.tasks.TaskId
import com.bitlakelab.iagallery.tasks.Tasks

/** A tool listed in the sidebar's Explore section and on the Explore page. */
data class ExploreItem(val id: String, val label: String, val description: String, val icon: ImageVector, val route: Route, val group: String)

object ExploreItems {
    private fun task(id: String): ExploreItem {
        val t = Tasks.byId(id)!!
        return ExploreItem(t.id, t.label, t.shortDescription, t.icon, Route.Task(t.id), t.category.label)
    }

    /** In the sidebar's order: the chat-shaped tools first. */
    val sidebar: List<ExploreItem> = listOf(
        task(TaskId.LLM_ASK_IMAGE),
        task(TaskId.LLM_ASK_AUDIO),
        task(TaskId.LLM_PROMPT_LAB),
        task(TaskId.LLM_AGENT_CHAT),
        task(TaskId.LLM_MOBILE_ACTIONS),
        task(TaskId.LLM_TINY_GARDEN),
        ExploreItem("voice", "Voice", "Dictation and read-aloud: engines and voices", Icons.Outlined.RecordVoiceOver, Route.Settings, "Tools"),
        task(TaskId.MP_SCRAPBOOK),
        task(TaskId.SMART_ALBUM).copy(label = "Media Search"),
        task(TaskId.VIDEO_MOMENT_FINDER),
        task(TaskId.DECISION_LAB),
        task(TaskId.BIOSAFETY_DOCS),
        ExploreItem("benchmark", "Benchmark", "Prefill and decode speed on this device", Icons.Outlined.Speed, Route.Benchmark(), "Tools"),
    )
}
