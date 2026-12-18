package com.bitlakelab.iagallery.feature.chat

import com.bitlakelab.iagallery.catalog.Capability
import com.bitlakelab.iagallery.tasks.TaskId

/** How a chat-shaped feature behaves: AI Chat, Ask Image, Audio Scribe and Agent Skills share one screen. */
data class ChatFeature(
    val taskId: String,
    val title: String,
    /** Catalog task the models come from. */
    val modelTask: String = taskId,
    val emptyTitle: String,
    val emptyBody: String,
    /** Attachments offered when the model has the capability. */
    val images: Boolean = false,
    val audio: Boolean = false,
    /** The feature needs this capability; without it the screen says so. */
    val requires: String? = null,
    /** One-tap prompts shown on an empty chat. */
    val starters: List<String> = emptyList(),
    /** Used when the user has not set one for the model. */
    val defaultSystemPrompt: String = "",
    val placeholder: String = "Type message…",
)

object ChatFeatures {
    val aiChat = ChatFeature(
        taskId = TaskId.LLM_CHAT, title = "AI Chat",
        emptyTitle = "Chat with an on-device LLM",
        emptyBody = "Everything runs on this device through the CAVS Mesh runtime.",
        images = true, audio = true,
        starters = listOf(
            "Explain how a rainbow forms, in three sentences.",
            "Write a haiku about the sea at night.",
            "Give me five ideas for a weekend trip without a car.",
        ),
    )

    val askImage = ChatFeature(
        taskId = TaskId.LLM_ASK_IMAGE, title = "Ask Image",
        emptyTitle = "Ask questions about images",
        emptyBody = "Add a photo from the gallery or the camera, then ask about it.",
        images = true, requires = Capability.IMAGE,
        starters = listOf("Describe this image.", "What objects are in this picture?", "Write a short caption for this photo."),
        placeholder = "Ask about the image…",
    )

    val audioScribe = ChatFeature(
        taskId = TaskId.LLM_ASK_AUDIO, title = "Audio Scribe",
        emptyTitle = "Transcribe and translate audio",
        emptyBody = "Record a clip or pick an audio file (up to 30 seconds), then choose what to do with it.",
        audio = true, requires = Capability.AUDIO,
        starters = listOf(
            "Transcribe the following speech segment in its original language.",
            "Transcribe the speech, then translate it into English.",
            "Transcribe the speech, then translate it into Spanish.",
            "Summarize what is said in this audio.",
        ),
        placeholder = "What to do with the audio…",
    )
}
