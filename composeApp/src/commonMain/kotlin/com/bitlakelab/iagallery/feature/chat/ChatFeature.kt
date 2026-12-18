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

    val agentSkills = ChatFeature(
        taskId = TaskId.LLM_AGENT_CHAT, title = "Agent Skills",
        emptyTitle = "Complete agentic tasks with skills",
        emptyBody = "The model loads skills and calls their tools: Wikipedia, maps, hashes, a mood log, email and more. " +
            "Try a prompt below, or manage the skills above.",
        requires = Capability.TOOLS,
        starters = listOf(
            "Use Wikipedia to tell me who Ada Lovelace was.",
            "Show the Eiffel Tower on an interactive map.",
            "Calculate the hash of \"hello world\".",
            "Log my mood as 8 today: a long walk in the sun.",
            "Start kitchen adventure",
            "Send an email to alex@example.com saying I will be ten minutes late.",
            "Generate a QR code for https://www.bitlakelab.com",
            "Spin the label \"IA Gallery\" on my head.",
        ),
        placeholder = "Ask the agent…",
    )
}
