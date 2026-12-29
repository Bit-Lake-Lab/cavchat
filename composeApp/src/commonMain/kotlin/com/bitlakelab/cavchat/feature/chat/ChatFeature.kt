package com.bitlakelab.cavchat.feature.chat

import com.bitlakelab.cavchat.tasks.TaskId

/** How the chat behaves: its conversations' folder, its empty state and its starters. */
data class ChatFeature(
    val taskId: String,
    val title: String,
    /** Catalog task the models come from. */
    val modelTask: String = taskId,
    val emptyTitle: String,
    val emptyBody: String,
    /** One-tap prompts shown on an empty chat. */
    val starters: List<String> = emptyList(),
    /** Used when the user has not set one for the model. */
    val defaultSystemPrompt: String = "",
    val placeholder: String = "Message CavChat…",
)

object ChatFeatures {
    /** The one chat: what it can take (images, video, audio, skills) follows the model. */
    val aiChat = ChatFeature(
        taskId = TaskId.LLM_CHAT, title = "CavChat",
        emptyTitle = "What would you like to ask?",
        emptyBody = "Everything runs on this device.",
        starters = listOf(
            "Explain how a rainbow forms, in three sentences.",
            "Write a haiku about the sea at night.",
            "Give me five ideas for a weekend trip without a car.",
            "Make a web page with a pomodoro timer.",
            "Make an Excel file for a monthly budget, with totals.",
        ),
    )
}
