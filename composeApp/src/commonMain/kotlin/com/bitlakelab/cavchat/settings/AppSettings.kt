package com.bitlakelab.cavchat.settings

import com.bitlakelab.cavchat.catalog.CatalogEntry
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode { System, Light, Dark }

@Serializable
enum class EngineMode {
    /** The CAVS Mesh runtime when this build has it, the demo engine otherwise. */
    Auto,
    /** Canned answers, no model: for trying the UI and for tests. */
    Demo,
}

@Serializable
enum class Accelerator { Auto, Cpu, Gpu }

/** Per-model generation settings, editable from every model screen (Gallery's "model config"). */
@Serializable
data class ModelConfig(
    val temperature: Float = 1.0f,
    val topK: Int = 64,
    val topP: Float = 0.95f,
    val maxTokens: Int = 1024,
    val accelerator: Accelerator = Accelerator.Auto,
    val thinking: Boolean = false,
    val systemPrompt: String = "",
)

@Serializable
data class AppSettings(
    /** The CAVS DB server models come from. Empty: the platform default. */
    val sourceUrl: String = "",
    /** Bearer token for the source, when it asks for one (`cavsdb serve` with a token). */
    val sourceToken: String = "",
    /** Where the catalog is refreshed from. Empty: `<source>/catalog.json`. */
    val catalogUrl: String = "",
    val engineMode: EngineMode = EngineMode.Auto,
    val theme: ThemeMode = ThemeMode.System,
    val threads: Int = 0,
    val acceptedLicenses: Set<String> = emptySet(),
    val modelConfigs: Map<String, ModelConfig> = emptyMap(),
    val importedModels: List<CatalogEntry> = emptyList(),
    /** Speech: "system" uses the platform's engines; otherwise a catalog model id. */
    val asrEngine: String = "system",
    val ttsEngine: String = "system",
    val readAloud: Boolean = false,
    val language: String = "en-US",
    /** The voice model's voice (Kokoro: `af_heart`, ...); empty for its default. */
    val ttsVoice: String = "",
    /** Read-aloud speed, 1 = normal. */
    val ttsSpeed: Float = 1f,
    /**
     * This installation's id for the optional account (the device object's `installation_id`):
     * a random UUID made the first time the user signs in, kept from then on.
     */
    val installationId: String = "",
)
