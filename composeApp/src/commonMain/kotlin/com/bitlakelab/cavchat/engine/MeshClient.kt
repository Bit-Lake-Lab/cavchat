package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavs.mesh.CavsMesh
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.DeviceInfo
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.cavs.mesh.Speech
import com.bitlakelab.cavs.mesh.Transcript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Every model call the app makes goes through this interface, shaped like the cavs-kmp SDK's
 * `CavsMesh` (docs/API.md §2): on phones the runtime embedded in the app ([SdkMeshClient]), on
 * desktop the runtime the computer's apps share (`cavs-mesh serve`). Tests give the app a fake.
 */
interface MeshClient : AutoCloseable {
    /** "cavs-mesh" for a runtime, something else for a stand-in. */
    val kind: String
    val runtimeVersion: String

    /**
     * Whether `EnsureOptions.device` chooses where a model runs. The runtime the computer's apps
     * share decides that itself, so the app neither offers the CPU nor falls back to it there.
     */
    val picksDevice: Boolean get() = true

    /**
     * Whether [ensure] on an installed model loads it into memory, as the runtime embedded in the
     * app does: then the app asks for it only when the model is about to be used. The runtime the
     * computer's apps share loads a model with its first message instead.
     */
    val ensureLoads: Boolean get() = true

    suspend fun catalog(): List<RemoteModel>

    /**
     * The catalog as this runtime reads it, as JSON: catalog v5 from our backend when the runtime
     * has model sources ([RuntimeInfo.sources]), else the hub's unified catalog (cavchat-cloud
     * docs/MODELS.md §2); null where this runtime cannot read it (the app keeps the copy it has).
     */
    suspend fun hubCatalog(): String? = null

    /**
     * Reads what a link holds and says whether this runtime runs it, downloading nothing
     * ([RuntimeInfo.links]). A link that cannot be read is an error ([LinkErrors]).
     */
    suspend fun resolveLink(ask: LinkAsk): LinkReport =
        throw com.bitlakelab.cavs.mesh.CavsMeshException(InstallErrors.UNSUPPORTED, "this model runtime does not install from links")

    /** The entry of installed [model] when it came from a link, as the runtime last listed it; null when it did not say so. */
    fun linkedEntry(model: String): com.bitlakelab.cavchat.catalog.CatalogEntry? = null

    /** What this runtime can do ([RuntimeInfo]); nothing beyond the basics when it does not say. */
    suspend fun runtimeInfo(): RuntimeInfo = RuntimeInfo()

    /**
     * The licence text of [model] as its publisher ships it (the Ollama licence layer, the
     * Hugging Face licence file), read by the runtime; null when the runtime cannot read it or
     * the model has none.
     */
    suspend fun licenseText(model: String): String? = null

    /**
     * The name [model] was installed under, as the runtime last listed it (the shared runtime
     * keeps the catalog entry a model came from); null where the runtime does not say.
     */
    fun installedName(model: String): String? = null

    /**
     * Downloads what [model] lacks and makes it ready. With [EnsureArgs.UPDATE] in the options'
     * `engineArgs`, an installed model whose catalog entry moved to a new version is updated.
     */
    fun ensure(model: String, options: EnsureOptions = EnsureOptions()): Flow<EnsureEvent>
    suspend fun installed(): List<InstalledModel>
    suspend fun remove(model: String): Long
    suspend fun unload(model: String)
    suspend fun chat(model: String, request: ChatRequest): ChatResponse
    fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent>
    suspend fun transcribe(model: String, wav: ByteArray, language: String? = null, timestamps: Boolean = false): Transcript
    suspend fun speak(model: String, text: String, voice: String? = null, speed: Float = 1f): Speech
    suspend fun resetSession(session: String)
    suspend fun deviceInfo(): DeviceInfo

    /**
     * What changes in the runtime, whoever changed it (see [RuntimeEvent]): a snapshot first, then
     * every change. Collect it for as long as the screen shows models; it does not end on its own.
     */
    fun events(): Flow<RuntimeEvent>
}

/**
 * What a runtime says it can do (serve's `/v1/status` `features` and `importer`, SOURCES.md §6).
 * Apps go by features, not by version numbers.
 */
data class RuntimeInfo(val features: Set<String> = emptySet(), val importer: Int? = null) {
    /** Catalog v5: models downloaded from their publishers and converted on the device. */
    val sources: Boolean get() = SOURCES in features

    /** Models installed from a link the user pastes. */
    val links: Boolean get() = LINKS in features

    companion object {
        const val SOURCES = "sources"
        const val RANGE_INSTALL = "range-install"
        const val LINKS = "links"
    }
}

/** Keys of [EnsureOptions.engineArgs] the app's clients read themselves (never passed on). */
object EnsureArgs {
    /** Download the catalog's newer version of an installed model. */
    const val UPDATE = "cavchat.update"

    /**
     * Convert an installed model again from what is on the device, at the version it has: its
     * converted copy is older than its catalog entry's `importer_min` (the runtime's `reconvert`).
     */
    const val RECONVERT = "cavchat.reconvert"

    /** Install the model from this link ([LinkAsk.json] as text) rather than from the catalog. */
    const val LINK = "cavchat.link"
}

/** What [SdkMeshClient] uses of the SDK's `CavsMesh` (an interface, so tests can stand in for it). */
interface EmbeddedMesh : AutoCloseable {
    val runtimeVersion: String
    suspend fun catalog(): List<RemoteModel>

    /** A `files` object read from the source now (nothing cached); fails offline. */
    suspend fun readTextFile(key: String): String

    /**
     * The backend's catalog v5 the runtime was given (`MeshConfig.catalog`), verified, with what
     * is installed, as JSON (the shape of serve's `/v1/catalog`); the copy kept on the device
     * when offline. Fails when no catalog was given or none was ever fetched.
     */
    suspend fun sourcesCatalog(): String = throw com.bitlakelab.cavs.mesh.CavsMeshException("MESH-E-NO-CATALOG", "no model catalog")

    /** A catalog v5 model's licence text as its publisher ships it; null when it ships none. */
    suspend fun licenseText(id: String): String? = null
    fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent>
    suspend fun installed(): List<InstalledModel>
    suspend fun remove(model: String): Long
    suspend fun unload(model: String)
    suspend fun chat(model: String, request: ChatRequest): ChatResponse
    fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent>
    suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean): Transcript
    suspend fun speak(model: String, text: String, voice: String?, speed: Float): Speech
    suspend fun resetSession(session: String)
    suspend fun deviceInfo(): DeviceInfo

    /** The SDK's own. */
    class Sdk(private val mesh: CavsMesh) : EmbeddedMesh {
        override val runtimeVersion: String get() = CavsMesh.runtimeVersion
        override suspend fun catalog() = mesh.catalog()
        override suspend fun readTextFile(key: String) = mesh.readTextFile(key)
        override suspend fun sourcesCatalog() = mesh.sourcesCatalog().json
        override suspend fun licenseText(id: String) = mesh.licenseText(id)
        override fun ensure(model: String, options: EnsureOptions) = mesh.ensure(model, options)
        override suspend fun installed() = mesh.installed()
        override suspend fun remove(model: String) = mesh.remove(model)
        override suspend fun unload(model: String) = mesh.unload(model)
        override suspend fun chat(model: String, request: ChatRequest) = mesh.chat(model, request)
        override fun chatStream(model: String, request: ChatRequest) = mesh.chatStream(model, request)
        override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean) =
            mesh.transcribe(model, wav, language, timestamps)
        override suspend fun speak(model: String, text: String, voice: String?, speed: Float) = mesh.speak(model, text, voice, speed)
        override suspend fun resetSession(session: String) = mesh.resetSession(session)
        override suspend fun deviceInfo() = mesh.deviceInfo()
        override fun close() = mesh.close()
    }
}

/**
 * The runtime embedded in the app (phones): a thin pass-through to the SDK, which also reports
 * what it does as [RuntimeEvent]s, since nothing else uses its store.
 *
 * The app names models by catalog id; the SDK by the exact string `ensure` was given, which is
 * the hub's reference with its version (`pocket-tts-100m` → `pocket-tts-en@v1`): it installs and
 * readies a model under that string, and every later call must use it.
 */
class SdkMeshClient(
    private val mesh: EmbeddedMesh,
    /** Whether the runtime was given the backend's model catalog (`MeshConfig.catalog`). */
    private val hasCatalog: Boolean = false,
    /**
     * Catalog id → the reference the source has it under. Ids missing here are references
     * already (catalogs before the unified one), or catalog v5 ids, which the runtime takes as
     * they are.
     */
    private val refs: () -> Map<String, String> = { emptyMap() },
) : MeshClient {
    constructor(mesh: CavsMesh, hasCatalog: Boolean = false, refs: () -> Map<String, String> = { emptyMap() }) :
        this(EmbeddedMesh.Sdk(mesh), hasCatalog, refs)

    /** What the last catalog read said: catalog v5 (and its importer), or the hub's. */
    @kotlin.concurrent.Volatile
    private var info: RuntimeInfo? = null

    override val kind = "cavs-mesh"
    override val runtimeVersion: String get() = mesh.runtimeVersion

    private val local = LocalRuntimeEvents { installed() }

    /** The string the SDK knows [id] by: the reference with its version, so a new one is a new download. */
    private fun ref(id: String) = refs()[id] ?: id

    override suspend fun catalog() = mesh.catalog()

    /**
     * The backend's catalog v5 when the runtime was given one and has it (fetched now, or the
     * copy kept on the device); else the hub's unified catalog, read from the source (offline it
     * fails and the app keeps its copy).
     */
    override suspend fun hubCatalog(): String {
        if (hasCatalog) {
            val v5 = try {
                mesh.sourcesCatalog()
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                // no catalog fetched yet (the backend has none, or this device was never online)
                null
            }
            if (v5 != null) {
                info = RuntimeInfo(featuresIn(v5) + RuntimeInfo.SOURCES, importerIn(v5))
                println("CavChat: ${runtimeSummary(v5)}")
                return v5
            }
        }
        info = RuntimeInfo()
        return mesh.readTextFile(Hub.CATALOG_KEY)
    }

    /** With model sources once the backend's catalog was read ([hubCatalog]). */
    override suspend fun runtimeInfo(): RuntimeInfo =
        info ?: if (hasCatalog) runCatching { hubCatalog() }.let { info ?: RuntimeInfo() } else RuntimeInfo().also { info = it }

    override suspend fun licenseText(model: String): String? =
        if (runtimeInfo().sources) mesh.licenseText(model) else null

    /**
     * A catalog model already installed is loaded at the version installed, with nothing
     * downloaded; [EnsureArgs.UPDATE] installs the catalog's newer version (the SDK's
     * `EnsureOptions.update`, as `CavsMesh.update` sets it).
     *
     * The SDK converts an installed copy again by itself when the catalog it reads now marks it
     * `reconvert`, and downloads first unless that converts from what the device holds. The
     * app's copy of that catalog may be older, so it is read again here, before the SDK's
     * `ensure`: a conversion that downloads (`reconvert_bytes` not `0`) is refused with
     * `MESH-E-RECONVERT`, as serve refuses the load, until the user asks for it
     * ([EnsureArgs.RECONVERT]); one that does not goes ahead, at the version installed.
     */
    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow {
        val update = options.update || EnsureArgs.UPDATE in options.engineArgs
        val asked = !update && EnsureArgs.RECONVERT in options.engineArgs
        val again = if (update || asked) null else reconvertBytesNow(model)
        if (again != null && again != 0L) {
            throw com.bitlakelab.cavs.mesh.CavsMeshException(
                InstallErrors.RECONVERT,
                "$model has to be converted again before it loads, which downloads " +
                    if (again > 0) "$again bytes" else "its files again",
            )
        }
        val keepsVersion = asked || again == 0L
        emitAll(
            mesh.ensure(ref(model), options.copy(engineArgs = options.engineArgs - EnsureArgs.UPDATE - EnsureArgs.RECONVERT - EnsureArgs.LINK, update = update))
                .reported(model, local, update, keepsVersion),
        )
    }

    /**
     * When the runtime's catalog says now that the installed [model] must be converted again
     * (`reconvert`): what that downloads (`reconvert_bytes`), or -1 when it does not say. Null
     * when it need not be, the model is not installed, or there is no catalog to read.
     */
    private suspend fun reconvertBytesNow(model: String): Long? {
        if (!hasCatalog) return null
        val name = ModelRefs.name(ref(model))
        if (mesh.installed().none { ModelRefs.name(it.model) == name }) return null
        val text = try {
            mesh.sourcesCatalog()
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            return null
        }
        val marked = com.bitlakelab.cavchat.catalog.UnifiedCatalog.reconvertBytesIn(text)
        if (model !in marked) return null
        return marked[model] ?: -1L
    }

    /** Installed models under their catalog ids (any version of a reference is its entry's). */
    override suspend fun installed() = mesh.installed().let { list ->
        val ids = refs().entries.associate { (id, r) -> ModelRefs.name(r) to id }
        list.map { m -> ids[ModelRefs.name(m.model)]?.let { m.copy(model = it) } ?: m }
    }

    /** Removes [model] under every reference it is installed as (an older version, a bare name). */
    override suspend fun remove(model: String): Long {
        val name = ModelRefs.name(ref(model))
        val keys = mesh.installed().map { it.model }.filter { ModelRefs.name(it) == name }.ifEmpty { listOf(ref(model)) }
        return keys.sumOf { mesh.remove(it) }.also { local.installedChanged() }
    }
    override suspend fun unload(model: String) = mesh.unload(ref(model)).also { local.installedChanged() }
    override suspend fun chat(model: String, request: ChatRequest) = mesh.chat(ref(model), request)
    override fun chatStream(model: String, request: ChatRequest) = mesh.chatStream(ref(model), request)
    override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean) =
        mesh.transcribe(ref(model), wav, language, timestamps)
    override suspend fun speak(model: String, text: String, voice: String?, speed: Float) =
        mesh.speak(ref(model), text, voice, speed)
    override suspend fun resetSession(session: String) = mesh.resetSession(session)
    override suspend fun deviceInfo() = mesh.deviceInfo()
    override fun events() = local.stream()
    override fun close() = mesh.close()
}

/** The runtime's importer version, beside the catalog's models (`"importer": 1`). */
/** The runtime's features a catalog v5 from the runtime names beside its importer (`features`). */
internal fun featuresIn(catalog: String): Set<String> = runCatching {
    val o = kotlinx.serialization.json.Json.parseToJsonElement(catalog) as kotlinx.serialization.json.JsonObject
    (o["features"] as? kotlinx.serialization.json.JsonArray).orEmpty()
        .mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
}.getOrDefault(emptySet())

/**
 * What a runtime's catalog v5 says of the runtime, for the log: its features and importer, and
 * how many models it marked with what they lack (`missing_features`) and lack something.
 */
internal fun runtimeSummary(catalog: String): String = runCatching {
    val o = kotlinx.serialization.json.Json.parseToJsonElement(catalog) as kotlinx.serialization.json.JsonObject
    val models = (o["models"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? kotlinx.serialization.json.JsonObject }
    val marked = models.mapNotNull { it["missing_features"] as? kotlinx.serialization.json.JsonArray }
    "model runtime features ${featuresIn(catalog).sorted()}, importer ${importerIn(catalog)}; catalog serial ${o["serial"]}: " +
        "${models.size} models, ${marked.size} marked with missing_features, ${marked.count { it.isNotEmpty() }} lacking a feature"
}.getOrElse { "model runtime catalog unreadable: ${it.message}" }

internal fun importerIn(catalog: String): Int? = runCatching {
    val o = kotlinx.serialization.json.Json.parseToJsonElement(catalog) as kotlinx.serialization.json.JsonObject
    (o["importer"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
}.getOrNull()

object ModelRefs {
    /** A reference's model name: without its version or digest (`pocket-tts-en@v1` → `pocket-tts-en`). */
    fun name(ref: String) = ref.substringBefore('#').substringBefore('@')

    /** The unified catalog's references by id (entries without one are left out). */
    fun of(entries: List<com.bitlakelab.cavchat.catalog.CatalogEntry>): Map<String, String> =
        entries.mapNotNull { e -> e.ref?.let { e.id to it } }.toMap()
}

/**
 * [this] `ensure` flow, also reported to [local]: its progress as [RuntimeEvent.Pull] (`load` is
 * not a download step), its end as [RuntimeEvent.PullDone] when it pulled something or was an
 * [update] (a model already installed is only loaded, at its version) and a new
 * [RuntimeEvent.Installed], or its failure as [RuntimeEvent.PullError]. A conversion again
 * ([keepsVersion]) converts what is installed, at its version: no pull to report done either.
 */
internal fun Flow<EnsureEvent>.reported(
    model: String,
    local: LocalRuntimeEvents,
    update: Boolean = false,
    keepsVersion: Boolean = false,
): Flow<EnsureEvent> = flow {
    // a model already installed is only loaded (it stays at its version): no pull to report done
    var pulled = update
    try {
        collect { ev ->
            when (ev) {
                is EnsureEvent.Progress -> InstallPhase.normalize(ev.phase).let { phase ->
                    if (phase in RuntimeEvent.PHASES) {
                        // resolving and materializing happen on a plain load too; these bring bytes in
                        if (phase in InstallPhase.STEPS && !keepsVersion) pulled = true
                        local.emit(RuntimeEvent.Pull(model, phase, ev.done, ev.total))
                    }
                }
                is EnsureEvent.Ready -> {
                    if (pulled) local.emit(RuntimeEvent.PullDone(model, ev.manifestId))
                    local.installedChanged()
                }
            }
            emit(ev)
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        local.emit(RuntimeEvent.PullError(model, "cancelled", "cancelled"))
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { local.installedChanged() }
        throw e
    } catch (t: Throwable) {
        val f = t as? InstallFailure
        local.emit(RuntimeEvent.PullError(model, t.meshCode() ?: "internal_error", t.message ?: "failed", f?.bytesNeeded, f?.bytesFree, f?.reason))
        throw t
    }
}
