package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavchat.catalog.Capability
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.License
import com.bitlakelab.cavchat.catalog.LinkSource
import com.bitlakelab.cavchat.catalog.ModelDefaults
import com.bitlakelab.cavchat.catalog.ModelKind
import com.bitlakelab.cavchat.catalog.ModelSource
import com.bitlakelab.cavchat.catalog.Product
import com.bitlakelab.cavchat.catalog.UnifiedCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** What the runtime is asked about a link: the link, and which of its files when it holds several models. */
data class LinkAsk(val url: String, val file: String? = null) {
    fun json(): JsonObject = buildJsonObject {
        put("url", url)
        file?.let { put("file", it) }
    }

    companion object {
        /** The link in a pasted [text]: people paste addresses without `https://`. */
        fun of(text: String, file: String? = null): LinkAsk {
            val t = text.trim().removeSurrounding("<", ">")
            return LinkAsk(if (SCHEME.containsMatchIn(t) || !ADDRESS.containsMatchIn(t)) t else "https://$t", file)
        }

        private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
        private val ADDRESS = Regex("""^[\w-]+(\.[\w-]+)+/""")
    }
}

/**
 * What a link holds and whether the runtime runs it (serve's `POST /v1/models/resolve`, runtime
 * 0.14.0, feature `links`). The runtime read the model's configuration and the headers of its
 * weights: nothing was downloaded.
 */
data class LinkReport(
    val id: String,
    val url: String,
    val name: String,
    val publisher: String?,
    val repo: String?,
    val page: String?,
    val license: String?,
    val supported: Boolean,
    /** Why not: `MESH-E-UNSUPPORTED`, or [CHOOSE] when one of [variants] has to be named. */
    val code: String?,
    /** Why not, as a sentence. */
    val reason: String?,
    /** False when the weights' headers could not be read before the download. */
    val checked: Boolean,
    val installed: Boolean,
    val kind: String?,
    val contextLength: Int?,
    val capabilities: List<String>,
    val file: String?,
    val variants: List<Variant>,
    val downloadBytes: Long,
    val installedBytes: Long,
    val bytesNeeded: Long?,
    val bytesFree: Long?,
    val notes: List<String>,
    /** Links to models in the page of a repository that holds none: offered, never followed. */
    val suggestions: List<String>,
) {
    data class Variant(val file: String, val bytes: Long, val suggested: Boolean)

    /** Whether the link holds several models and one has to be chosen. */
    val mustChoose: Boolean get() = !supported && code == CHOOSE && variants.isNotEmpty()

    /**
     * Why the app cannot add it, in plain words; null when it can. The runtime's refusal first,
     * then the app's own: it uses chat, dictation and read-aloud models, not embeddings.
     */
    fun refusal(): String? = when {
        !supported -> "This model is not supported: " + sentence(reason ?: "the model runtime cannot run it")
        kind != null && kind !in USED_KINDS -> "$name is not a chat or voice model, so CavChat has no use for it."
        else -> null
    }

    /** What to know before installing it. */
    fun warnings(): List<String> = buildList {
        addAll(notes.map { n -> sentence(n).replaceFirstChar { it.uppercase() } })
        if (!checked) add("It could not be checked beforehand: it is checked once downloaded.")
        if (bytesNeeded != null && bytesFree != null && bytesNeeded > bytesFree) {
            add(InstallErrors.describe(InstallErrors.NO_SPACE, "", bytesNeeded = bytesNeeded, bytesFree = bytesFree).text)
        }
    }

    /** The model as an entry of the app's list; [ask] is what the runtime is asked for to install it. */
    fun entry(ask: LinkAsk): CatalogEntry {
        val k = kind ?: ModelKind.CHAT
        return CatalogEntry(
            id = id,
            displayName = name,
            description = DESCRIPTION,
            model = id,
            bytes = installedBytes.takeIf { it > 0 } ?: downloadBytes,
            minRamGb = ramFor(installedBytes.takeIf { it > 0 } ?: downloadBytes),
            tasks = UnifiedCatalog.tasksFor(k, capabilities),
            capabilities = capabilities,
            defaults = ModelDefaults(maxContext = contextLength),
            license = license?.let { License(it, page) },
            kind = k,
            products = listOf(Product.CHAT),
            contextLength = contextLength,
            modelUrl = page,
            sources = listOfNotNull(publisher),
            downloadBytes = downloadBytes,
            link = LinkSource(ask.url, ask.file, repo, page),
        )
    }

    companion object {
        const val CHOOSE = "MESH-E-CHOOSE"
        const val DESCRIPTION = "Added from a link."
        private val USED_KINDS = setOf(ModelKind.CHAT, ModelKind.SPEECH_TO_TEXT, ModelKind.TEXT_TO_SPEECH)

        fun sentence(text: String): String = text.trim().let { if (it.endsWith('.') || it.endsWith('!') || it.endsWith('?')) it else "$it." }

        /** The memory a model of [bytes] asks for: its weights, and some for the conversation and the app. */
        internal fun ramFor(bytes: Long): Double? =
            if (bytes <= 0) null else (kotlin.math.ceil((bytes * 1.2 / GIB + 1.0) * 2) / 2)

        private const val GIB = 1024.0 * 1024 * 1024

        fun parse(text: String): LinkReport {
            val o = Json.parseToJsonElement(text) as JsonObject
            return LinkReport(
                id = o.str("id").orEmpty(),
                url = o.str("url").orEmpty(),
                name = o.str("name") ?: o.str("id").orEmpty(),
                publisher = o.str("publisher"),
                repo = o.str("repo"),
                page = o.str("page"),
                license = o.str("license"),
                supported = o.bool("supported") == true,
                code = o.str("code"),
                reason = o.str("reason"),
                checked = o.bool("checked") != false,
                installed = o.bool("installed") == true,
                kind = o.str("kind"),
                contextLength = o.long("context_length")?.toInt(),
                capabilities = capabilitiesOf(o),
                file = o.str("file"),
                variants = (o["variants"] as? JsonArray).orEmpty().mapNotNull { v ->
                    val vo = v as? JsonObject ?: return@mapNotNull null
                    Variant(vo.str("file") ?: return@mapNotNull null, vo.long("size_bytes") ?: 0L, vo.bool("default") == true)
                },
                downloadBytes = o.long("size_bytes") ?: 0L,
                installedBytes = o.long("installed_bytes") ?: 0L,
                bytesNeeded = o.long("bytes_needed"),
                bytesFree = o.long("bytes_free"),
                notes = o.strings("notes"),
                suggestions = o.strings("suggestions"),
            )
        }

        /**
         * The entry of an installed model as the runtime lists it (`GET /v1/models`), when it came
         * from a link; null for the catalog's own.
         */
        fun installedEntry(o: JsonObject): CatalogEntry? {
            val link = o["link"] as? JsonObject ?: return null
            val id = o.str("id") ?: return null
            // one the app has no use for (an embedding model) is only offered for removal, as a leftover
            val kind = (o.str("kind") ?: ModelKind.CHAT).takeIf { it in USED_KINDS } ?: return null
            val capabilities = capabilitiesOf(o)
            val bytes = o.long("size_bytes") ?: 0L
            val context = o.long("context_length")?.toInt()
            return CatalogEntry(
                id = id,
                displayName = o.str("name") ?: id,
                description = DESCRIPTION,
                model = id,
                bytes = bytes,
                minRamGb = ramFor(bytes),
                tasks = UnifiedCatalog.tasksFor(kind, capabilities),
                capabilities = capabilities,
                defaults = ModelDefaults(maxContext = context),
                kind = kind,
                products = listOf(Product.CHAT) +
                    if (kind == ModelKind.CHAT && Capability.TOOLS in capabilities) listOf(Product.CODE) else emptyList(),
                contextLength = context,
                modelUrl = link.str("page"),
                sources = listOfNotNull(link.str("publisher")),
                link = LinkSource(link.str("url").orEmpty(), link.str("file"), link.str("repo"), link.str("page")),
            )
        }

        private fun capabilitiesOf(o: JsonObject): List<String> =
            (o["capabilities"] as? JsonObject).orEmpty().filterValues { (it as? JsonPrimitive)?.booleanOrNull == true }.keys.toList()

        private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
        private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
        private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
        private fun JsonObject.strings(key: String) =
            (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }
}

/** A link the runtime could not read, in plain words. */
object LinkErrors {
    const val SOURCE_DENIED = "MESH-E-SOURCE-DENIED"
    const val ACCEPTS = "a model on GitHub, Hugging Face or Ollama, or the address of a .gguf file"

    fun describe(t: Throwable): String {
        val said = LinkReport.sentence(t.message.orEmpty().replace(PREFIX, "").ifBlank { "the link could not be read" })
        return when (InstallErrors.codeOf(t.meshCode(), t.message.orEmpty())) {
            InstallErrors.SOURCE_UNREACHABLE -> "Could not reach that address. Check the connection and try again."
            InstallErrors.SOURCE_GONE -> "There is nothing at that address, or it is private: $said"
            SOURCE_DENIED -> "That model is private, or its page asks to accept its terms first, so CavChat cannot read it."
            InstallErrors.UNSUPPORTED -> "This link is not supported: $said"
            "invalid_request" -> "This is not a link to a model. Paste $ACCEPTS."
            else -> said.replaceFirstChar { it.uppercase() }
        }
    }

    private val PREFIX = Regex("^(?:[a-z ]+: )?(?:MESH-E-[A-Z-]+: )?")
}
