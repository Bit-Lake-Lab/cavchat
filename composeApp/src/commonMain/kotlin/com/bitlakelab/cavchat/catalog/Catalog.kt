package com.bitlakelab.cavchat.catalog

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * The model catalog the app shows. It reads three formats into the same entries:
 *
 * - catalog v5 (cavchat-cloud docs/SOURCES.md §4): our backend's signed catalog, whose models are
 *   downloaded from their publishers (Ollama, Hugging Face) and converted on the device;
 * - the unified catalog of the model hub (`cavchat/catalog.json`, `"version": 4`, cavchat-cloud
 *   docs/MODELS.md §2), shared with CavCode: the local hub and older runtimes;
 * - the app's former catalog (`"schema": 1`, cavs-kmp docs/API.md §3), still read for imported
 *   entries and the tests.
 *
 * One entry per model a user can pick; `model` is the name the app asks the runtime for.
 */
@Serializable
data class Catalog(
    val schema: Int = 1,
    val source: String? = null,
    val models: List<CatalogEntry> = emptyList(),
    /** The unified catalog's `version` (4), 0 for the former format. */
    val version: Int = 0,
    /** The key the hub signs every model with (unified catalog). */
    val signingKey: String? = null,
    /** Catalog v5: the backend's serial for this catalog (it only grows). */
    val serial: Long? = null,
    /** Catalog v5: the newest importer version the catalog knows. */
    val importerLatest: Int? = null,
    /**
     * The runtime could not fetch a good catalog (no network, a bad signature, an older serial)
     * and serves the last good copy it kept.
     */
    val offline: Boolean = false,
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
    /**
     * Its role ([ModelKind]): `chat` (picked in the chat), `speech_to_text` (dictation) or
     * `text_to_speech` (read-aloud). Always set once parsed.
     */
    val kind: String = "",
    /** Where it is offered ([Product]): `chat` (this app), `code` (CavCode), or both. */
    val products: List<String> = emptyList(),
    val family: String? = null,
    /** Per product, the tier it is the first pick for on that much RAM: `small`, `medium`, `large`. */
    val recommended: Map<String, String> = emptyMap(),
    /** A speech model's voices. */
    val voices: List<Voice> = emptyList(),
    /** The context it is loaded with, in tokens. */
    val contextLength: Int? = null,
    /** The hub's exact reference (`gemma-4-e4b-it@v2`), when the catalog gives one. */
    val ref: String? = null,
    /** Who made it, for credits: the original model's author and page. */
    val author: String? = null,
    val modelUrl: String? = null,
    /**
     * Catalog v5: no longer offered. A copy already on the device stays usable and can be
     * removed; it cannot be installed or updated.
     */
    val retired: Boolean = false,
    /**
     * Catalog v5: where the bytes come from, in order of preference ([ModelSource]): `ollama`,
     * `hf` or `cavsdb`. Empty for older catalogs (the hub itself).
     */
    val sources: List<String> = emptyList(),
    /** Catalog v5: the model's version (an integer that grows with every new upstream digest). */
    val catalogVersion: Int? = null,
    /** Catalog v5: the oldest runtime importer that can install this version. */
    val importerMin: Int? = null,
    /** Catalog v5: what installing this version downloads from its publisher, 0 when unknown. */
    val downloadBytes: Long = 0,
    /**
     * Catalog v5 as the runtime passes it on: the features of the version's `requires` (SOURCES.md
     * §3, such as `ollama-tensors`) that the runtime lacks (`missing_features`). The runtime
     * refuses a version with any (`MESH-E-ENGINE-TOO-OLD`): only a newer CavChat installs it.
     */
    val missingFeatures: List<String> = emptyList(),
    /**
     * On this device, but no entry of the catalog the runtime reads now names it: installed from
     * an earlier catalog (v4's Pocket TTS `pocket-tts-en` is v5's `pocket-tts-100m`) or dropped
     * from it. Made by the app, never by a catalog ([com.bitlakelab.cavchat.models.Leftovers]):
     * it can only be removed.
     */
    val leftover: Boolean = false,
    /**
     * Added from a link the user pasted, not from a catalog: what the runtime is asked for to
     * install it. Made by the app ([com.bitlakelab.cavchat.engine.LinkReport]).
     */
    val link: LinkSource? = null,
) {
    fun supports(task: String): Boolean = task in tasks
    /** Whether the model has [capability]; also accepts the names Gallery's allowlist uses. */
    fun has(capability: String): Boolean = Capability.matches(capabilities, capability)

    /** Whether the source serves this model now. */
    val downloadable: Boolean
        get() = !retired && !isSystem && !isFileObject && (status == null || status.lowercase() in SERVED_STATUSES)

    /** Whether the runtime runs it (as far as the catalog knows). */
    val runnable: Boolean get() = status == null || status.lowercase() in READY_STATUSES

    /** The platform's own service (Gallery's ML Kit entries): nothing to download. */
    val isSystem: Boolean get() = status?.lowercase() == "system"

    /** A file stored as a CAVS DB object ("files:<key>") rather than a model the runtime loads. */
    val isFileObject: Boolean get() = model.startsWith("files:")

    /** Download size in bytes, 0 when unknown (the unified catalog's `size_bytes`). */
    val sizeBytes: Long get() = bytes

    /** CavCode lists it too: installing or removing it here does it there as well. */
    val sharedWithCode: Boolean get() = Product.CODE in products

    /** The tier it is recommended at for [product], null when it is not a first pick there. */
    fun recommendedFor(product: String = Product.CHAT): String? = recommended[product]

    /** The publisher the bytes come from first, as people know it ("Ollama"); null for our hub. */
    val sourceName: String? get() = sources.firstNotNullOfOrNull(ModelSource::displayName)
        ?: link?.url?.substringAfter("://", "")?.substringBefore('/')?.takeIf { it.isNotEmpty() }

    /** The version the runtime installs it at, as the runtime names versions (`v2`); null when unknown. */
    val wantedVersion: String?
        get() = ref?.let(UnifiedCatalog::versionOf) ?: catalogVersion?.let { "v$it" }

    /** Whether a runtime whose importer is [importer] is too old to install it (SOURCES.md §6). */
    fun needsNewerImporter(importer: Int?): Boolean = importer != null && importerMin != null && importer < importerMin

    /**
     * Whether a runtime whose importer is [importer] is too old to install this version: it asks
     * for a newer importer, or for a feature the runtime says it lacks ([missingFeatures]).
     */
    fun needsNewerRuntime(importer: Int?): Boolean = needsNewerImporter(importer) || missingFeatures.isNotEmpty()

    companion object {
        val READY_STATUSES = setOf("ready", "available", "published", "served", "ok")
        val SERVED_STATUSES = READY_STATUSES + setOf("runtime-pending", "stored")
    }
}

/** Where a model added from a link comes from: the link, its file when one was chosen, the repository and its page. */
@Serializable
data class LinkSource(val url: String, val file: String? = null, val repo: String? = null, val page: String? = null)

@Serializable
data class ModelDefaults(
    val topK: Int? = null,
    val topP: Float? = null,
    val temperature: Float? = null,
    val maxTokens: Int? = null,
    val maxContext: Int? = null,
    val devices: List<String> = emptyList(),
    /**
     * The penalties the publisher prescribes (LFM2's repetition penalty 1.05). The runtime applies
     * the catalog entry's own when a request leaves them out, as the chat does while the user
     * cannot change them.
     */
    val repetitionPenalty: Float? = null,
    val presencePenalty: Float? = null,
    val frequencyPenalty: Float? = null,
    val repeatLastN: Int? = null,
)

@Serializable
data class Voice(
    val id: String,
    val name: String = id,
    val language: String? = null,
)

/** The unified catalog's `kind`. */
object ModelKind {
    const val CHAT = "chat"
    const val SPEECH_TO_TEXT = "speech_to_text"
    const val TEXT_TO_SPEECH = "text_to_speech"
    /** Older catalogs' embedding and segmentation models, which the unified catalog does not list. */
    const val OTHER = "other"
}

/** The unified catalog's `products`. */
object Product {
    const val CHAT = "chat"
    const val CODE = "code"
}

/** Catalog v5's source kinds (SOURCES.md §3). */
object ModelSource {
    const val OLLAMA = "ollama"
    const val HUGGING_FACE = "hf"
    const val CAVSDB = "cavsdb"
    const val GITHUB = "github"

    /** The publisher a kind names, as people know it; null for our own hub. */
    fun displayName(kind: String): String? = when (kind) {
        OLLAMA -> "Ollama"
        HUGGING_FACE -> "Hugging Face"
        GITHUB -> "GitHub"
        else -> null
    }
}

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

/**
 * Capability names. The unified catalog's are [TEXT], [VISION], [AUDIO], [TOOLS], [REASONING],
 * [SPEECH_TO_TEXT] and [TEXT_TO_SPEECH]; the former catalog's names for the same things
 * ([IMAGE], [THINKING], [TRANSCRIBE], [SPEAK]) match them too, either way round.
 */
object Capability {
    const val TEXT = "text"
    /** Images; the chat sends a video as frames, so a model with vision takes videos too. */
    const val VISION = "vision"
    /** Spoken input: an audio part in the chat. */
    const val AUDIO = "audio"
    /** Function calling: skills use it, and CavCode needs it. */
    const val TOOLS = "tools"
    /** Thinking that can be switched on. */
    const val REASONING = "reasoning"
    const val SPEECH_TO_TEXT = "speech_to_text"
    const val TEXT_TO_SPEECH = "text_to_speech"

    const val IMAGE = "image"
    const val THINKING = "thinking"
    const val TRANSCRIBE = "transcribe"
    const val SPEAK = "speak"
    const val EMBED = "embed"
    const val EMBED_IMAGE = "embed_image"
    const val SEGMENT = "segment"

    /** The unified catalog's capability keys, in the order the app shows them. */
    val UNIFIED = listOf(TEXT, VISION, AUDIO, TOOLS, REASONING, SPEECH_TO_TEXT, TEXT_TO_SPEECH)

    /** Names that mean the same capability (the former catalog's, Gallery's allowlist names). */
    private val SYNONYMS: List<Set<String>> = listOf(
        setOf(VISION, IMAGE),
        setOf(REASONING, THINKING),
        setOf(SPEECH_TO_TEXT, TRANSCRIBE, "asr"),
        setOf(TEXT_TO_SPEECH, SPEAK, "tts"),
        setOf(EMBED, "embeddings", "embedding"),
        setOf(SEGMENT, "segmentation"),
    )

    private fun namesFor(wanted: String): Set<String> = SYNONYMS.firstOrNull { wanted in it } ?: setOf(wanted)

    fun matches(capabilities: List<String>, wanted: String): Boolean {
        if (namesFor(wanted).any { it in capabilities }) return true
        // an embedding model that also lists image input embeds images
        if (wanted == EMBED_IMAGE) return matches(capabilities, EMBED) && matches(capabilities, VISION)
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

/**
 * Reads any catalog format (see [Catalog]). The backend's signed envelope (`{payload, signature,
 * key}`, SOURCES.md §4) is read for its payload: the runtime checks the signature of the catalog
 * it installs from, and this copy only says what to show.
 */
fun parseCatalog(text: String): Catalog {
    var root = CatalogJson.parseToJsonElement(text).jsonObject
    val payload = (root["payload"] as? JsonPrimitive)?.contentOrNull
    if (payload != null && root["models"] == null) {
        @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
        root = CatalogJson.parseToJsonElement(kotlin.io.encoding.Base64.decode(payload).decodeToString()).jsonObject
    }
    val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: 0
    if (version >= UnifiedCatalog.MIN_VERSION) return UnifiedCatalog.read(root, version)
    val c = CatalogJson.decodeFromJsonElement(Catalog.serializer(), root)
    return c.copy(models = c.models.map { it.normalized() })
}

/** Fills in what the former format leaves out: the [CatalogEntry.kind] and the products. */
fun CatalogEntry.normalized(): CatalogEntry {
    val k = kind.ifEmpty {
        when {
            has(Capability.TEXT) || tasks.any { it.startsWith("llm_") } -> ModelKind.CHAT
            has(Capability.SPEECH_TO_TEXT) -> ModelKind.SPEECH_TO_TEXT
            has(Capability.TEXT_TO_SPEECH) -> ModelKind.TEXT_TO_SPEECH
            else -> ModelKind.OTHER
        }
    }
    return copy(kind = k, products = products.ifEmpty { listOf(Product.CHAT) })
}

/**
 * The unified catalog (cavchat-cloud docs/MODELS.md §2) as the app's entries. The runtime is asked
 * for a model by its `id`: the shared runtime knows models by id, and the phones' runtime is given
 * the matching `ref` underneath. Tasks are derived from the kind and capabilities, for the screens
 * that still pick models by task.
 */
object UnifiedCatalog {
    const val MIN_VERSION = 2

    /** Catalog v5: models whose bytes come from their publishers (SOURCES.md §4). */
    const val SOURCES_VERSION = 5

    fun read(root: JsonObject, version: Int): Catalog {
        val models = (root["models"] as? JsonArray).orEmptyList().mapNotNull { (it as? JsonObject)?.let(::entry) }
        return Catalog(
            schema = 1, version = version, models = models, signingKey = root.string("signing_key"),
            serial = root.long("serial"), importerLatest = root.int("importer_latest"),
            offline = (root["offline"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    /**
     * Whether the catalog lists [m] for the apps: never a model the registry keeps hidden or the
     * runtime does not run (`support.native: false`), whatever a catalog says around it.
     */
    private fun listed(m: JsonObject): Boolean {
        if (m.string("state") == "hidden") return false
        val support = m["support"] as? JsonObject ?: return true
        return (support["native"] as? JsonPrimitive)?.booleanOrNull != false
    }

    fun entry(m: JsonObject): CatalogEntry? {
        val id = m.string("id") ?: return null
        if (!listed(m)) return null
        val caps = (m["capabilities"] as? JsonObject).orEmptyObject()
            .filterValues { (it as? JsonPrimitive)?.booleanOrNull == true }.keys
        val kind = m.string("kind") ?: when {
            Capability.SPEECH_TO_TEXT in caps && Capability.TEXT !in caps -> ModelKind.SPEECH_TO_TEXT
            Capability.TEXT_TO_SPEECH in caps && Capability.TEXT !in caps -> ModelKind.TEXT_TO_SPEECH
            else -> ModelKind.CHAT
        }
        // a chat model reads text, and a speech model has its own kind's capability, whether or not
        // the catalog says so
        val capabilities = buildList {
            if (kind == ModelKind.CHAT) add(Capability.TEXT)
            if (kind == ModelKind.SPEECH_TO_TEXT) add(Capability.SPEECH_TO_TEXT)
            if (kind == ModelKind.TEXT_TO_SPEECH) add(Capability.TEXT_TO_SPEECH)
            addAll(Capability.UNIFIED.filter { it in caps })
            addAll(caps.filter { it !in Capability.UNIFIED }.sorted())
        }.distinct()
        val products = (m["products"] as? JsonArray).orEmptyList().mapNotNull { it.stringOrNull() }
            .ifEmpty { listOf(Product.CHAT) }
        val sampling = (m["sampling"] as? JsonObject).orEmptyObject()
        val source = m["source"] as? JsonObject
        val context = m.int("context_length")
        return CatalogEntry(
            id = id,
            displayName = m.string("name") ?: id,
            description = m.string("description").orEmpty(),
            model = id,
            bytes = m.long("size_bytes") ?: 0L,
            minRamGb = m.double("min_ram_gb"),
            tasks = tasksFor(kind, capabilities),
            capabilities = capabilities,
            defaults = ModelDefaults(
                topK = sampling.int("top_k"),
                topP = sampling.double("top_p")?.toFloat(),
                temperature = sampling.double("temperature")?.toFloat(),
                maxTokens = sampling.int("max_tokens"),
                maxContext = context,
                repetitionPenalty = sampling.double("repetition_penalty")?.toFloat(),
                presencePenalty = sampling.double("presence_penalty")?.toFloat(),
                frequencyPenalty = sampling.double("frequency_penalty")?.toFloat(),
                repeatLastN = sampling.int("repeat_last_n"),
            ),
            license = m.string("license")?.let { License(id = it, url = m.string("license_url")) },
            origin = source?.string("model")?.let { Origin(repo = it) },
            status = m.string("status"),
            kind = kind,
            products = products,
            family = m.string("family"),
            recommended = recommended(m["recommended"]),
            voices = (m["voices"] as? JsonArray).orEmptyList().mapNotNull { v ->
                when (v) {
                    is JsonObject -> v.string("id")?.let { Voice(it, v.string("name") ?: it, v.string("language")) }
                    is JsonPrimitive -> v.stringOrNull()?.let { Voice(it) }
                    else -> null
                }
            },
            contextLength = context,
            ref = m.string("ref"),
            author = source?.string("author"),
            modelUrl = source?.string("model_url"),
            retired = (m["retired"] as? JsonPrimitive)?.booleanOrNull == true || m.string("state") == "retired",
            sources = sourceKinds(m),
            // v5's `version` is the model's (an integer); older catalogs have none per model
            catalogVersion = (m["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull,
            importerMin = m.int("importer_min"),
            downloadBytes = m.long("download_bytes") ?: 0L,
            missingFeatures = (m["missing_features"] as? JsonArray).orEmptyList().mapNotNull { it.stringOrNull() },
        )
    }

    /**
     * v5 `sources[].kind`, in order of preference, after the `publisher` serve names (the source
     * it installs from); none for older catalogs (our hub's).
     */
    private fun sourceKinds(m: JsonObject): List<String> =
        (listOfNotNull(m.string("publisher")) + (m["sources"] as? JsonArray).orEmptyList().mapNotNull { (it as? JsonObject)?.string("kind") }).distinct()

    /** The ids the shared runtime's copy of the catalog marks `update_available`. */
    fun updatesIn(text: String): Set<String> = updateBytesIn(text).keys

    /**
     * The installed ids the runtime's copy of the catalog marks `reconvert` (their converted copy
     * is older than the entry's `importer_min`, whatever version is installed: SOURCES.md §6),
     * each with what converting it again downloads on this device (`reconvert_bytes`): `0` when
     * it is converted again from what the device holds; null when the runtime does not say.
     */
    fun reconvertBytesIn(text: String): Map<String, Long?> = runCatching {
        val root = CatalogJson.parseToJsonElement(text).jsonObject
        (root["models"] as? JsonArray).orEmptyList().mapNotNull { m ->
            val o = m as? JsonObject ?: return@mapNotNull null
            val id = o.string("id")?.takeIf { (o["reconvert"] as? JsonPrimitive)?.booleanOrNull == true }
            id?.let { it to o.long("reconvert_bytes") }
        }.toMap()
    }.getOrDefault(emptyMap())

    /**
     * The ids the runtime's copy of the catalog marks `update_available`, each with what its
     * update downloads (`update_bytes`, SOURCES.md §9), or null when the runtime does not say
     * (offline, or a runtime before 0.9.2).
     */
    fun updateBytesIn(text: String): Map<String, Long?> = runCatching {
        val root = CatalogJson.parseToJsonElement(text).jsonObject
        (root["models"] as? JsonArray).orEmptyList().mapNotNull { m ->
            val o = m as? JsonObject ?: return@mapNotNull null
            val id = o.string("id")?.takeIf { (o["update_available"] as? JsonPrimitive)?.booleanOrNull == true }
            id?.let { it to o.long("update_bytes") }
        }.toMap()
    }.getOrDefault(emptyMap())

    /** The version a reference names: `gemma-4-e4b-it@v2#gguf` -> `v2`; null when it names none. */
    fun versionOf(ref: String): String? =
        ref.substringAfter('@', "").substringBefore('#').takeIf { it.matches(Regex("v\\d+")) }

    /** The former catalog's task ids for what a model of [kind] with [capabilities] does. */
    fun tasksFor(kind: String, capabilities: List<String>): List<String> = when (kind) {
        ModelKind.CHAT -> buildList {
            add("llm_chat")
            add("llm_prompt_lab")
            if (Capability.matches(capabilities, Capability.VISION)) add("llm_ask_image")
            if (Capability.matches(capabilities, Capability.AUDIO)) add("llm_ask_audio")
            if (Capability.matches(capabilities, Capability.TOOLS)) add("llm_agent_chat")
        }
        ModelKind.SPEECH_TO_TEXT -> listOf("asr")
        ModelKind.TEXT_TO_SPEECH -> listOf("tts")
        else -> emptyList()
    }

    /** `{"chat": "small"}`; a bare tier (CavCode's catalog before products) is CavCode's. */
    private fun recommended(e: JsonElement?): Map<String, String> = when (e) {
        is JsonObject -> e.mapNotNull { (k, v) -> v.stringOrNull()?.let { k to it } }.toMap()
        is JsonPrimitive -> e.stringOrNull()?.takeIf { e.isString && it.isNotBlank() }?.let { mapOf(Product.CODE to it) }.orEmpty()
        else -> emptyMap()
    }

    private fun JsonElement.stringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.string(key: String): String? = this[key]?.stringOrNull()
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
    private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject?.orEmptyObject(): JsonObject = this ?: JsonObject(emptyMap())
    private fun JsonArray?.orEmptyList(): List<JsonElement> = this ?: emptyList()
}
