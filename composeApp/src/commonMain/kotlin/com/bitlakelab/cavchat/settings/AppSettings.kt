package com.bitlakelab.cavchat.settings

import com.bitlakelab.cavchat.catalog.CatalogEntry
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode { System, Light, Dark }

@Serializable
enum class Accelerator { Auto, Cpu, Gpu }

/** Per-model generation settings, editable from every model screen (Gallery's "model config"). */
@Serializable
data class ModelConfig(
    val temperature: Float = 1.0f,
    val topK: Int = 64,
    val topP: Float = 0.95f,
    val maxTokens: Int = 1024,
    /**
     * The catalog entry's penalties. The chat does not send them while the user cannot change them:
     * the runtime applies the entry's own.
     */
    val repetitionPenalty: Float? = null,
    val presencePenalty: Float? = null,
    val frequencyPenalty: Float? = null,
    val repeatLastN: Int? = null,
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
    /**
     * The backend's model catalog the embedded runtime (phones) reads (catalog v5: a URL, a
     * `file://` URL or a path). Empty: the build's ([com.bitlakelab.cavchat.BuildConfig.MODELS_CATALOG]);
     * `hub`: none, the source's catalog only. The desktop's shared runtime reads its own
     * `config.json` instead.
     */
    val modelsCatalog: String = "",
    val theme: ThemeMode = ThemeMode.System,
    val threads: Int = 0,
    val acceptedLicenses: Set<String> = emptySet(),
    val modelConfigs: Map<String, ModelConfig> = emptyMap(),
    val importedModels: List<CatalogEntry> = emptyList(),
    /** The models added from a link here, while they are installed or being installed. */
    val linkedModels: List<CatalogEntry> = emptyList(),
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
     * made the first time the user signs in ([com.bitlakelab.cavchat.platform.Platform.newInstallationId]), kept from then on.
     */
    val installationId: String = "",
    /** The chat's models may make files (a web page, a spreadsheet…): they are told how. */
    val createFiles: Boolean = true,
    /** Catalog ids the user starred in the model picker; they show first there. */
    val favoriteModels: List<String> = emptyList(),
    /** The chat model new chats start with; empty: the one picked last. */
    val defaultModel: String = "",
    /** The chat model picked last in the model picker. */
    val lastModel: String = "",
    /**
     * Catalog ids whose install this app started and that had not ended when it last ran: they
     * go on when the app starts again, from what the runtime already has on disk.
     */
    val pendingInstalls: List<String> = emptyList(),
    /** The name and email typed in "Report a problem" last time, offered again (signed out only). */
    val reportName: String = "",
    val reportEmail: String = "",
    /**
     * CavCode: move a computer's traffic to a direct connection when one is possible (the same
     * network), instead of keeping it on the relay. Still end-to-end encrypted.
     */
    val directConnections: Boolean = true,
    /**
     * CavCode: look for this account's computers on the local network, and reach them there when
     * the internet or the relay is out of reach (local sessions). Only computers of the same
     * account can answer.
     */
    val findComputersNearby: Boolean = true,
)
