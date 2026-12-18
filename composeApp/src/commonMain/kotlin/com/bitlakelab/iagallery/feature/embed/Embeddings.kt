package com.bitlakelab.iagallery.feature.embed

import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.platform.Files
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.sqrt

/**
 * EmbeddingGemma's prompts: a query and a document are embedded with different prefixes, as the
 * model card says; images and sounds go in as they are.
 */
object EmbedPrompts {
    fun query(q: String) = "task: search result | query: $q"
    fun document(text: String, title: String = "none") = "title: $title | text: $text"
    fun classification(text: String) = "task: classification | query: $text"
}

fun cosine(a: FloatArray, b: FloatArray): Float {
    var dot = 0f; var na = 0f; var nb = 0f
    for (i in 0 until minOf(a.size, b.size)) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
    return if (na == 0f || nb == 0f) 0f else dot / (sqrt(na) * sqrt(nb))
}

/** Something embedded: a photo, a video frame, a passage of a document. */
@Serializable
data class IndexItem(
    val id: String,
    val label: String,
    /** A file of the item (photo, frame) under the feature's folder. */
    val file: String? = null,
    val text: String? = null,
    /** Milliseconds into a video, for a frame. */
    val atMs: Long? = null,
    /** Which source (document, video) it came from. */
    val source: String? = null,
    val vector: List<Float>,
)

data class Hit(val item: IndexItem, val score: Float)

/** A feature's index: items and their vectors, kept as JSON in `<data dir>/<name>/index.json`. */
class EmbeddingIndex(dataDir: String, name: String) {
    val dir = Files.join(dataDir, name)
    private val path = Files.join(dir, "index.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Stored(val model: String = "", val items: List<IndexItem> = emptyList())

    private var stored: Stored = Files.readText(path)?.let { runCatching { json.decodeFromString(Stored.serializer(), it) }.getOrNull() } ?: Stored()

    val items: List<IndexItem> get() = stored.items
    /** The model the vectors came from; vectors of another model are not comparable. */
    val model: String get() = stored.model

    fun add(model: String, new: List<IndexItem>) {
        val keep = if (stored.model.isNotEmpty() && stored.model != model) emptyList() else stored.items
        stored = Stored(model, keep + new)
        save()
    }

    /**
     * Makes the vectors [model]'s: when they came from another model, [embed] gives each item
     * its new vector (from the file or text it keeps); items it returns null for are dropped.
     * Returns how many items were embedded again.
     */
    suspend fun ensureModel(model: String, embed: suspend (IndexItem) -> FloatArray?): Int {
        if (stored.model == model || stored.items.isEmpty()) return 0
        val again = stored.items.mapNotNull { item -> embed(item)?.let { item.copy(vector = it.toList()) } }
        stored = Stored(model, again)
        save()
        return again.size
    }

    fun remove(predicate: (IndexItem) -> Boolean) {
        stored.items.filter(predicate).forEach { it.file?.let { f -> Files.delete(Files.join(dir, f)) } }
        stored = stored.copy(items = stored.items.filterNot(predicate))
        save()
    }

    fun clear() = remove { true }

    fun file(name: String) = Files.join(dir, name)

    fun search(query: FloatArray, limit: Int = 10, filter: (IndexItem) -> Boolean = { true }): List<Hit> =
        stored.items.filter(filter).map { Hit(it, cosine(query, it.vector.toFloatArray())) }
            .sortedByDescending { it.score }.take(limit)

    private fun save() {
        Files.mkdirs(dir)
        Files.writeText(path, json.encodeToString(Stored.serializer(), stored))
    }
}

/** The runtime's embeddings for [entry] (made ready first by the feature's model host). */
class Embedder(private val engines: EngineManager) {
    suspend fun texts(entry: CatalogEntry, texts: List<String>): List<FloatArray> =
        if (texts.isEmpty()) emptyList() else texts.chunked(16).flatMap { engines.client.embed(entry.model, it) }

    suspend fun parts(entry: CatalogEntry, parts: List<Part>): List<FloatArray> =
        if (parts.isEmpty()) emptyList() else parts.chunked(4).flatMap { engines.client.embedParts(entry.model, it) }

    companion object {
        /** What went wrong, saying so plainly when the model as installed takes text only. */
        fun describe(entry: CatalogEntry?, t: Throwable): String =
            if (entry != null && com.bitlakelab.iagallery.engine.RuntimeSupport.isUnsupported(t)) {
                "${entry.displayName}, as installed, embeds text only: this copy of the model has no image or audio tower. " +
                    "(${com.bitlakelab.iagallery.models.ModelManager.describe(t)})"
            } else {
                com.bitlakelab.iagallery.models.ModelManager.describe(t)
            }
    }
}

/** Splits a document into passages of about [size] characters, on paragraph and sentence ends, overlapping a little. */
object Chunker {
    fun chunks(text: String, size: Int = 700, overlap: Int = 120): List<String> {
        val clean = text.replace("\r\n", "\n").trim()
        if (clean.length <= size) return listOf(clean).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        var start = 0
        while (start < clean.length) {
            var end = minOf(clean.length, start + size)
            if (end < clean.length) {
                val window = clean.substring(start, end)
                val cut = listOf(window.lastIndexOf("\n\n"), window.lastIndexOf(". "), window.lastIndexOf('\n'))
                    .firstOrNull { it > size / 2 }
                if (cut != null) end = start + cut + 1
            }
            out += clean.substring(start, end).trim()
            if (end >= clean.length) break
            start = maxOf(end - overlap, start + 1)
            // start on a word
            while (start < clean.length && start > 0 && !clean[start - 1].isWhitespace()) start++
        }
        return out.filter { it.isNotBlank() }
    }
}
