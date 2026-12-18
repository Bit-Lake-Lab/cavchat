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

    // Gallery's sample prompts
    val mobileActions = ChatFeature(
        taskId = TaskId.LLM_MOBILE_ACTIONS, title = "Mobile Actions",
        emptyTitle = "Control your device with simple commands",
        emptyBody = "The model turns what you ask into a function call, and the app does it: the flashlight, a contact, " +
            "an email, a calendar event, a place on the map, the Wi-Fi settings.",
        requires = Capability.TOOLS,
        starters = listOf(
            "Turn on flashlight",
            "Turn off flashlight",
            "Create contact John Smith with email address js@example.com and phone number 123 456 7890.",
            "Send an email to js@example.com with subject \"Meeting\" and body \"Hi John, let's meet at 3pm tomorrow.\"",
            "Create a calendar event at 2:30pm tomorrow for \"team meeting\"",
            "Show Googleplex on map",
            "Open WIFI settings",
        ),
        placeholder = "Ask for an action…",
    )

    val tinyGarden = ChatFeature(
        taskId = TaskId.LLM_TINY_GARDEN, title = "Tiny Garden",
        emptyTitle = "Plant, water and harvest by talking",
        emptyBody = "Plots are numbered 1 to 9, left to right and top to bottom. Two waterings make a flower bloom; " +
            "harvest 5 sunflowers to unlock daisies, 6 daisies for roses, 8 roses for the secret seed.",
        requires = Capability.TOOLS,
        starters = listOf(
            "Plant sunflowers in the top row",
            "Water the top row",
            "Water plots 1, 2 and 3 again",
            "Harvest the top row",
            "Plant sunflowers everywhere",
        ),
        placeholder = "Tell the garden what to do…",
    )
}
