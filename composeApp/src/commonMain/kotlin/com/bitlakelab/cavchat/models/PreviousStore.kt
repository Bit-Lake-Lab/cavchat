package com.bitlakelab.cavchat.models

import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.platform.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The models the app's previous version kept in a store of its own (desktop: `<app data>/mesh`),
 * before every model went to the computer's shared runtime (cavchat-cloud docs/MODELS.md §6).
 *
 * On first run every model installed there that the unified catalog has is downloaded into the
 * shared runtime (over a local hub, a copy). The old folder is never deleted by itself: [state]
 * says when it can be, and [free] deletes it when the person asks.
 */
class PreviousStore(
    /** The previous version's store: holds `pins.json`, the models it had installed. */
    val dir: String,
    private val catalog: CatalogRepository,
    private val models: ModelManager,
    private val scope: CoroutineScope,
    /** What was done, kept between runs. */
    private val recordPath: String,
    /** Whether a previous version still running has the store open. */
    private val inUse: () -> Boolean = { false },
) {
    data class State(
        /** The old store is there. */
        val present: Boolean = false,
        /** Its size on disk. */
        val bytes: Long = 0,
        /** The catalog ids of the models it held that the unified catalog has. */
        val movable: List<String> = emptyList(),
        /** The names of the models it held that the unified catalog does not have (lost when freed). */
        val notInCatalog: List<String> = emptyList(),
        /** Movable models not yet in the shared runtime. */
        val waiting: List<String> = emptyList(),
        /** A previous version of the app is running on it. */
        val inUse: Boolean = false,
    ) {
        /** "Free N GB used by the previous version" can be offered: every model it held has moved or was declined. */
        val canFree: Boolean get() = present && waiting.isEmpty() && !inUse
    }

    @Serializable
    private data class Record(
        /** Models moved into the shared runtime, or found there already. */
        val moved: Set<String> = emptySet(),
        /** Models whose move the person cancelled: not tried again. */
        val declined: Set<String> = emptySet(),
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val record = MutableStateFlow(readRecord())
    /** What [scan] found, all at once. */
    private data class Scan(val present: Boolean = false, val names: List<String> = emptyList(), val bytes: Long = 0, val open: Boolean = false)

    private val scanned = MutableStateFlow(Scan())
    private val _state = MutableStateFlow(State())

    val state: StateFlow<State> = _state.asStateFlow()

    init {
        scope.launch {
            combine(scanned, catalog.catalog, models.status, record) { sc, c, status, rec -> compute(sc, c.models, status, rec) }
                .collect { _state.value = it }
        }
    }

    private fun compute(s: Scan, entries: List<CatalogEntry>, status: Map<String, ModelStatus>, rec: Record): State {
        val (movable, lost) = match(s.names, entries)
        val ids = movable.map { it.id }
        return State(
            present = s.present,
            bytes = s.bytes,
            movable = ids,
            notInCatalog = lost,
            waiting = ids.filter { it !in rec.declined && status[it] !is ModelStatus.Installed },
            inUse = s.present && s.open,
        )
    }

    /** Reads the old store: whether it is there, what it held and its size. */
    suspend fun scan() = withContext(Dispatchers.IO) {
        val names = installedIn(dir)
        val present = names != null || Files.isDirectory(dir)
        scanned.value = Scan(present, names.orEmpty(), if (present) Files.treeSize(dir) else 0L, present && inUse())
    }

    /**
     * Moves what the old store held into the shared runtime: every movable model not there yet,
     * not moved before and not declined. Needs the unified catalog (from the hub) to be loaded.
     */
    suspend fun migrate() = lock.withLock {
        scan()
        val held = scanned.value.names
        if (!scanned.value.present || held.isEmpty()) return@withLock
        val c = catalog.catalog.value
        if (c.version < 2) return@withLock
        models.refresh()
        val (movable, _) = match(held, c.models)
        val rec = record.value
        movable.filter { models.isInstalled(it.id) }.map { it.id }.takeIf { it.isNotEmpty() }?.let { found ->
            save(rec.copy(moved = rec.moved + found))
        }
        val toMove = movable.filter { it.id !in record.value.moved && it.id !in record.value.declined && !models.isInstalled(it.id) }
        if (toMove.isEmpty()) return@withLock
        // one at a time: they come one after another in the model list, and models of one family
        // share files that two downloads at once would both write
        moving = scope.launch {
            toMove.forEach { entry ->
                // the previous version accepted the licence when it downloaded the model
                if (models.needsLicense(entry)) models.acceptLicense(entry)
                models.download(entry)
                follow(entry)
            }
        }
    }

    private var moving: kotlinx.coroutines.Job? = null

    /** Waits for the moves [migrate] started (tests). */
    suspend fun awaitMoves() {
        moving?.join()
    }

    /** Records how the move of [entry] ended: moved, or declined when the person cancelled it. */
    private suspend fun follow(entry: CatalogEntry) {
        var downloading = false
        val end = models.status.first { all ->
            val s = all[entry.id]
            if (s is ModelStatus.Downloading) downloading = true
            s is ModelStatus.Installed || s is ModelStatus.Failed || (downloading && (s == null || s is ModelStatus.NotInstalled))
        }[entry.id]
        when (end) {
            is ModelStatus.Installed -> save(record.value.let { it.copy(moved = it.moved + entry.id) })
            is ModelStatus.Failed -> Unit // tried again on the next start
            else -> save(record.value.let { it.copy(declined = it.declined + entry.id) })
        }
    }

    /**
     * Deletes the old store when [State.canFree]; the bytes freed, 0 when it could not be.
     * Only on the person's request.
     */
    suspend fun free(): Long = lock.withLock {
        scan()
        val s = compute(scanned.value, catalog.catalog.value.models, models.status.value, record.value)
        if (!s.canFree) return@withLock 0L
        val bytes = s.bytes
        withContext(Dispatchers.IO) { Files.delete(dir) }
        scan()
        bytes
    }

    private fun save(r: Record) {
        record.update { r }
        runCatching { Files.writeText(recordPath, json.encodeToString(Record.serializer(), r)) }
    }

    private fun readRecord(): Record =
        Files.readText(recordPath)?.let { runCatching { json.decodeFromString(Record.serializer(), it) }.getOrNull() } ?: Record()

    companion object {
        /** The names in the store's `pins.json`; null when it has none. */
        fun installedIn(dir: String): List<String>? {
            val text = Files.readText(Files.join(dir, "pins.json")) ?: return null
            val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            return o.keys.toList()
        }

        /**
         * The catalog entries the old names stand for (an entry's id, or its reference without the
         * version: `pocket-tts-en` is `pocket-tts-100m`), and the names no entry has.
         */
        fun match(names: List<String>, entries: List<CatalogEntry>): Pair<List<CatalogEntry>, List<String>> {
            val found = mutableListOf<CatalogEntry>()
            val lost = mutableListOf<String>()
            // a leftover is on the shared runtime already and offered nowhere: nothing to move
            val offered = entries.filter { !it.leftover }
            names.forEach { name ->
                val e = offered.firstOrNull { it.id == name }
                    ?: offered.firstOrNull { it.ref?.substringBefore('@')?.substringBefore('#') == name }
                if (e == null) lost += name else if (found.none { it.id == e.id }) found += e
            }
            return found to lost
        }
    }
}
