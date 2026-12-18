package com.bitlakelab.iagallery.tasks

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Biotech
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/** Task ids: Google AI Edge Gallery's, so features and catalog entries map one to one. */
object TaskId {
    const val LLM_CHAT = "llm_chat"
    const val LLM_PROMPT_LAB = "llm_prompt_lab"
    const val LLM_ASK_IMAGE = "llm_ask_image"
    const val LLM_ASK_AUDIO = "llm_ask_audio"
    const val LLM_AGENT_CHAT = "llm_agent_chat"
    const val LLM_MOBILE_ACTIONS = "llm_mobile_actions"
    const val LLM_TINY_GARDEN = "llm_tiny_garden"
    const val SMART_ALBUM = "smart_album"
    const val VIDEO_MOMENT_FINDER = "video_moment_finder"
    const val DECISION_LAB = "decision_lab"
    const val BIOSAFETY_DOCS = "biosafety_docs"
    const val XR_LANGUAGE_TEACHER = "llm_xr_language_teacher"
    const val MP_SCRAPBOOK = "mp_scrapbook"
    const val TTS = "tts"
    const val ASR = "asr"
}

enum class TaskCategory(val label: String) {
    Llm("Chat and text"),
    Agents("Agents"),
    Embeddings("Search and decide"),
    Experimental("Experimental"),
}

data class GalleryTask(
    val id: String,
    val label: String,
    val shortDescription: String,
    val description: String,
    val icon: ImageVector,
    val color: Color,
    val category: TaskCategory,
    /** Catalog task ids whose models this feature can use. */
    val modelTasks: List<String> = listOf(id),
)

object Tasks {
    val all: List<GalleryTask> = listOf(
        GalleryTask(
            TaskId.LLM_CHAT, "AI Chat", "Chat with an on-device LLM",
            "Chat with on-device large language models", Icons.Outlined.Chat, Color(0xFF4285F4), TaskCategory.Llm,
        ),
        GalleryTask(
            TaskId.LLM_PROMPT_LAB, "Prompt Lab", "Single turn use cases",
            "Single turn use cases with on-device large language models", Icons.Outlined.Science, Color(0xFF34A853), TaskCategory.Llm,
        ),
        GalleryTask(
            TaskId.LLM_ASK_IMAGE, "Ask Image", "Ask questions about images",
            "Ask questions about images with on-device large language models", Icons.Outlined.ImageSearch, Color(0xFFF9AB00), TaskCategory.Llm,
        ),
        GalleryTask(
            TaskId.LLM_ASK_AUDIO, "Audio Scribe", "Transcribe and translate audio",
            "Instantly transcribe and/or translate audio clips using on-device large language models",
            Icons.Outlined.GraphicEq, Color(0xFFEA4335), TaskCategory.Llm,
        ),
        GalleryTask(
            TaskId.LLM_AGENT_CHAT, "Agent Skills", "Complete agentic tasks with chat",
            "Chat with on-device large language models with skills and tools", Icons.Outlined.AutoAwesome, Color(0xFF9334E6), TaskCategory.Agents,
        ),
        GalleryTask(
            TaskId.LLM_MOBILE_ACTIONS, "Mobile Actions", "Device actions by voice or text",
            "Perform various device actions through FunctionGemma", Icons.Outlined.Smartphone, Color(0xFF12B5CB), TaskCategory.Agents,
        ),
        GalleryTask(
            TaskId.LLM_TINY_GARDEN, "Tiny Garden", "Use natural language to plant",
            "Use natural language to plant, water, and harvest in this fully offline mini-game. Powered by the " +
                "experimental FunctionGemma 270M: it works well on simple instructions, less so on complex ones.",
            Icons.Outlined.Spa, Color(0xFF1E8E3E), TaskCategory.Agents,
        ),
        GalleryTask(
            TaskId.SMART_ALBUM, "Instant Media Search", "Organize and search photos locally",
            "Organize and search your photos and videos locally with EmbeddingGemma 2", Icons.Outlined.PhotoLibrary,
            Color(0xFFE8710A), TaskCategory.Embeddings,
        ),
        GalleryTask(
            TaskId.VIDEO_MOMENT_FINDER, "Video Moment Finder", "Search for moments in videos",
            "Search for moments in videos using natural language with EmbeddingGemma 2", Icons.Outlined.VideoLibrary,
            Color(0xFFD93025), TaskCategory.Embeddings,
        ),
        GalleryTask(
            TaskId.DECISION_LAB, "Decision Lab", "Zero-token structured decisions",
            "Evaluate Boolean, Choice, and Score schemas in a single embedding forward pass with calibrated " +
                "probabilities and zero token decoding.",
            Icons.Outlined.Rule, Color(0xFF7CB342), TaskCategory.Embeddings,
        ),
        GalleryTask(
            TaskId.BIOSAFETY_DOCS, "Biosafety Docs", "Ask your documents (RAG)",
            "Retrieve passages from your documents with EmbeddingGemma 2 and answer with an on-device LLM",
            Icons.Outlined.Biotech, Color(0xFF00897B), TaskCategory.Embeddings,
            modelTasks = listOf(TaskId.BIOSAFETY_DOCS, TaskId.SMART_ALBUM, TaskId.LLM_CHAT),
        ),
        GalleryTask(
            TaskId.XR_LANGUAGE_TEACHER, "XR Language Teacher", "Learn languages with your camera",
            "Point the camera at things, hear and say their names, and keep vocabulary cards",
            Icons.Outlined.School, Color(0xFF5E35B1), TaskCategory.Experimental,
            modelTasks = listOf(TaskId.LLM_ASK_IMAGE),
        ),
        GalleryTask(
            TaskId.MP_SCRAPBOOK, "Scrapbook", "Cut out objects with Magic touch",
            "Tap an object in a photo to cut it out, then arrange the cutouts on a page",
            Icons.Outlined.ContentCut, Color(0xFFC2185B), TaskCategory.Experimental,
        ),
    )

    /** Speech models are managed in the model manager but have no tile of their own. */
    val speech: List<GalleryTask> = listOf(
        GalleryTask(TaskId.ASR, "Speech recognition", "Dictation models", "Models that turn speech into text",
            Icons.Outlined.Mic, Color(0xFF546E7A), TaskCategory.Experimental),
        GalleryTask(TaskId.TTS, "Text to speech", "Read-aloud voices", "Models that read text aloud",
            Icons.Outlined.RecordVoiceOver, Color(0xFF546E7A), TaskCategory.Experimental),
    )

    fun byId(id: String): GalleryTask? = (all + speech).firstOrNull { it.id == id }
}
