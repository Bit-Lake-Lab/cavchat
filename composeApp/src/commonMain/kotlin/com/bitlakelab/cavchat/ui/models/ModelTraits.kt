package com.bitlakelab.cavchat.ui.models

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardVoice
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.ui.graphics.vector.ImageVector
import com.bitlakelab.cavchat.catalog.Capability
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.ModelKind

/**
 * What a model does, as the model picker shows and filters it. The catalog's capability names
 * (old and new, see [Capability]) map onto these; a model with vision takes videos too, as frames.
 */
enum class ModelTrait(val label: String, val icon: ImageVector, val description: String) {
    Text("Text", Icons.Outlined.Notes, "Reads and writes text"),
    Vision("Images", Icons.Outlined.Image, "Understands images"),
    Video("Video", Icons.Outlined.Movie, "Understands videos (as frames)"),
    Audio("Audio", Icons.Outlined.GraphicEq, "Understands speech and sounds"),
    Tools("Tools", Icons.Outlined.Build, "Uses skills and tools"),
    Reasoning("Reasoning", Icons.Outlined.Lightbulb, "Can think before answering"),
    Dictation("Dictation", Icons.Outlined.KeyboardVoice, "Turns speech into text"),
    ReadAloud("Read aloud", Icons.AutoMirrored.Outlined.VolumeUp, "Reads answers aloud"),
    ;

    /** For the speech models' roles rather than the chat models'. */
    val speech: Boolean get() = this == Dictation || this == ReadAloud

    fun of(e: CatalogEntry): Boolean = when (this) {
        Text -> isChat(e)
        Vision, Video -> isChat(e) && e.has(Capability.VISION)
        Audio -> isChat(e) && e.has(Capability.AUDIO)
        Tools -> isChat(e) && e.has(Capability.TOOLS)
        Reasoning -> isChat(e) && e.has(Capability.REASONING)
        Dictation -> e.kind == ModelKind.SPEECH_TO_TEXT || (!isChat(e) && e.has(Capability.SPEECH_TO_TEXT))
        ReadAloud -> e.kind == ModelKind.TEXT_TO_SPEECH || (!isChat(e) && e.has(Capability.TEXT_TO_SPEECH))
    }

    companion object {
        fun isChat(e: CatalogEntry): Boolean =
            e.kind == ModelKind.CHAT || (e.kind.isEmpty() && e.has(Capability.TEXT))

        /** The icons a model's row shows: what it takes besides text, or its speech role. */
        fun badges(e: CatalogEntry): List<ModelTrait> = entries.filter { it != Text && it.of(e) }

        /**
         * Whether [e] passes the picker's [filters]: every chat trait asked for, and when only
         * speech roles are asked for, one of them.
         */
        fun matches(e: CatalogEntry, filters: Set<ModelTrait>): Boolean {
            if (filters.isEmpty()) return true
            val chat = filters.filter { !it.speech }
            val speech = filters.filter { it.speech }
            return if (isChat(e)) chat.isNotEmpty() && chat.all { it.of(e) }
            else speech.any { it.of(e) }
        }

        /** Whether [e] matches [query]: its name, id, family, author or description. */
        fun search(e: CatalogEntry, query: String): Boolean {
            val q = query.trim()
            if (q.isEmpty()) return true
            return q.split(Regex("\\s+")).all { w ->
                listOfNotNull(e.displayName, e.id, e.family, e.author, e.description).any { it.contains(w, ignoreCase = true) }
            }
        }
    }
}
