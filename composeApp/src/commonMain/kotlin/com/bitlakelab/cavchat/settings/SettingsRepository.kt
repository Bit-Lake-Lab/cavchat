package com.bitlakelab.cavchat.settings

import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Platform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

/** The app's settings, kept as one JSON file in the data directory. */
class SettingsRepository(private val platform: Platform) {
    private val path = Files.join(platform.dataDir, "settings.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; prettyPrint = true }
    private val state = MutableStateFlow(load())

    val settings: StateFlow<AppSettings> = state.asStateFlow()

    /** The source URL in effect: the user's, or the platform default. */
    val sourceUrl: String get() = state.value.sourceUrl.ifBlank { platform.defaultSourceUrl }

    val catalogUrl: String get() = effectiveCatalogUrl(state.value, platform.defaultSourceUrl)

    /** The model catalog the embedded runtime reads ([AppSettings.modelsCatalog]); null: none. */
    val modelsCatalog: String? get() = effectiveModelsCatalog(state.value.modelsCatalog)

    fun update(change: (AppSettings) -> AppSettings) {
        state.update(change)
        save(state.value)
    }

    /** The installation id, made once and then kept as it is (see [AppSettings.installationId]). */
    fun installationId(): String {
        state.value.installationId.takeIf { it.isNotBlank() }?.let { return it }
        val id = platform.newInstallationId()
        update { if (it.installationId.isBlank()) it.copy(installationId = id) else it }
        return state.value.installationId
    }

    fun modelConfig(entry: CatalogEntry): ModelConfig =
        state.value.modelConfigs[entry.id] ?: defaultConfig(entry)

    fun setModelConfig(id: String, config: ModelConfig) =
        update { it.copy(modelConfigs = it.modelConfigs + (id to config)) }

    private fun load(): AppSettings =
        Files.readText(path)?.let { runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
            ?: AppSettings()

    private fun save(s: AppSettings) {
        runCatching { Files.writeText(path, json.encodeToString(AppSettings.serializer(), s)) }
    }

    companion object {
        fun defaultConfig(entry: CatalogEntry): ModelConfig {
            val d = entry.defaults
            // The catalog's devices say where a model can run, not where it runs fastest here: the
            // runtime's auto keeps it on the GPU where that is faster (Apple's, a discrete one) and
            // on the CPU where the GPU is slower, as on phones (a Pixel 10 Pro's PowerVR runs
            // Gemma 4 E2B at a fifth of its CPU's prefill and a third of its decode). The user
            // can still pick the GPU.
            val accel = if (d.devices.firstOrNull()?.lowercase() == "cpu") Accelerator.Cpu else Accelerator.Auto
            return ModelConfig(
                temperature = d.temperature ?: 1.0f,
                topK = d.topK ?: 64,
                topP = d.topP ?: 0.95f,
                maxTokens = (d.maxTokens ?: 1024).coerceAtMost(4096),
                repetitionPenalty = d.repetitionPenalty,
                presencePenalty = d.presencePenalty,
                frequencyPenalty = d.frequencyPenalty,
                repeatLastN = d.repeatLastN,
                accelerator = accel,
            )
        }

        /** `hub` (or a build without one): no catalog v5; empty: the build's. */
        fun effectiveModelsCatalog(setting: String, built: String = com.bitlakelab.cavchat.BuildConfig.MODELS_CATALOG): String? =
            when (val c = setting.trim().ifBlank { built.trim() }) {
                "", HUB -> null
                else -> c
            }

        /** [AppSettings.modelsCatalog] for the source's catalog only (no catalog v5). */
        const val HUB = "hub"

        fun effectiveCatalogUrl(s: AppSettings, defaultSource: String): String =
            s.catalogUrl.ifBlank { catalogUrlFor(s.sourceUrl.ifBlank { defaultSource }) }

        /**
         * Where a CAVS DB server keeps the unified catalog: the object `cavchat/catalog.json` in
         * namespace `files` (a runtime that reads the hub itself is asked instead).
         */
        fun catalogUrlFor(source: String): String = source.trimEnd('/') + "/v1/objects/data?ns=files&key=cavchat/catalog.json"
    }
}
