package com.bitlakelab.iagallery.catalog

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The model catalog (cavs-kmp docs/API.md §3), plus the "status" field the models track adds.
 * One entry per model a user can pick; `model` is the name the runtime resolves at the source.
 */
@Serializable
data class Catalog(
    val schema: Int = 1,
    val source: String? = null,
    val models: List<CatalogEntry> = emptyList(),
)

@Serializable
data class CatalogEntry(
    val id: String,
    val displayName: String,
    val description: String = "",
    val model: String,
    val bytes: Long = 0,
    val minRamGb: Double? = null,
    val tasks: List<String> = emptyList(),
    val capabilities: List<String> = emptyList(),
    val defaults: ModelDefaults = ModelDefaults(),
    val license: License? = null,
    val origin: Origin? = null,
    /**
     * Set by the models track: "ready" (runs on the CAVS Mesh native engine from the repository),
     * "runtime-pending" (stored, signed and served; the runtime does not run it yet), "system"
     * (the platform's own service, nothing to download).
     */
    val status: String? = null,
    /** Added on this device from a local file rather than from the catalog. */
    val imported: Boolean = false,
) {
    fun supports(task: String): Boolean = task in tasks
    /** Whether the model has [capability]; also accepts the names Gallery's allowlist uses. */
    fun has(capability: String): Boolean = Capability.matches(capabilities, capability)

    /** Whether the source serves this model now. */
    val downloadable: Boolean
        get() = !isSystem && !isFileObject && (status == null || status.lowercase() in SERVED_STATUSES)

    /** Whether the runtime runs it (as far as the catalog knows). */
    val runnable: Boolean get() = status == null || status.lowercase() in READY_STATUSES

    /** The platform's own service (Gallery's ML Kit entries): nothing to download. */
    val isSystem: Boolean get() = status?.lowercase() == "system"

    /** A file stored as a CAVS DB object ("files:<key>") rather than a model the runtime loads. */
    val isFileObject: Boolean get() = model.startsWith("files:")

    companion object {
        val READY_STATUSES = setOf("ready", "available", "published", "served", "ok")
        val SERVED_STATUSES = READY_STATUSES + setOf("runtime-pending", "stored")
    }
}

@Serializable
data class ModelDefaults(
    val topK: Int? = null,
    val topP: Float? = null,
    val temperature: Float? = null,
    val maxTokens: Int? = null,
    val maxContext: Int? = null,
    val devices: List<String> = emptyList(),
)

@Serializable
data class License(
    val id: String,
    val url: String? = null,
    val mustAccept: Boolean = false,
)

@Serializable
data class Origin(
    val repo: String? = null,
    val revision: String? = null,
)

/** Capability names used in the catalog. */
object Capability {
    const val TEXT = "text"
    const val IMAGE = "image"
    const val AUDIO = "audio"
    const val TOOLS = "tools"
    const val THINKING = "thinking"
    const val EMBED = "embed"
    const val EMBED_IMAGE = "embed_image"
    const val TRANSCRIBE = "transcribe"
    const val SPEAK = "speak"
    const val SEGMENT = "segment"

    /** Gallery's allowlist names ("embeddings", "asr", "tts", "segmentation") for the same things. */
    private val ALIASES = mapOf(
        EMBED to setOf("embeddings", "embedding"),
        TRANSCRIBE to setOf("asr"),
        SPEAK to setOf("tts"),
        SEGMENT to setOf("segmentation"),
    )

    fun matches(capabilities: List<String>, wanted: String): Boolean {
        if (wanted in capabilities) return true
        if (ALIASES[wanted].orEmpty().any { it in capabilities }) return true
        // an embedding model that also lists image input embeds images
        if (wanted == EMBED_IMAGE) return matches(capabilities, EMBED) && IMAGE in capabilities
        return false
    }
}

val CatalogJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    encodeDefaults = true
    prettyPrint = true
}

fun parseCatalog(text: String): Catalog = CatalogJson.decodeFromString(Catalog.serializer(), text)
