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

    suspend fun catalog(): List<RemoteModel>

    /**
     * The unified catalog (cavchat-cloud docs/MODELS.md §2) as this runtime reads it from its hub,
     * as JSON; null where this runtime cannot read it (the app then keeps the copy it has).
     */
    suspend fun hubCatalog(): String? = null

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

/** Keys of [EnsureOptions.engineArgs] the app's clients read themselves (never passed on). */
object EnsureArgs {
    /** Download the catalog's newer version of an installed model. */
    const val UPDATE = "cavchat.update"
}

/**
 * The runtime embedded in the app (phones): a thin pass-through to the SDK, which also reports
 * what it does as [RuntimeEvent]s, since nothing else uses its store.
 */
class SdkMeshClient(
    private val mesh: CavsMesh,
    /**
     * Catalog id → the reference the source has it under (`pocket-tts-100m` → `pocket-tts-en@v1`):
     * the app names models by id, the embedded runtime by reference. Ids missing here are
     * references already (catalogs before the unified one).
     */
    private val refs: () -> Map<String, String> = { emptyMap() },
) : MeshClient {
    override val kind = "cavs-mesh"
    override val runtimeVersion: String get() = CavsMesh.runtimeVersion

    private val local = LocalRuntimeEvents { installed() }

    /** The reference to fetch: with its version, so a new one in the catalog is a new download. */
    private fun ref(id: String) = refs()[id] ?: id

    /** The name the runtime keeps a model under: the reference without its version. */
    private fun name(id: String) = ModelRefs.name(ref(id))

    override suspend fun catalog() = mesh.catalog()
    override fun ensure(model: String, options: EnsureOptions) =
        mesh.ensure(ref(model), options.copy(engineArgs = options.engineArgs - EnsureArgs.UPDATE)).reported(model, local)
    override suspend fun installed() = mesh.installed().let { list ->
        val ids = refs().entries.associate { (id, r) -> ModelRefs.name(r) to id }
        list.map { m -> ids[ModelRefs.name(m.model)]?.let { m.copy(model = it) } ?: m }
    }
    override suspend fun remove(model: String) = mesh.remove(name(model)).also { local.installedChanged() }
    override suspend fun unload(model: String) = mesh.unload(name(model)).also { local.installedChanged() }
    override suspend fun chat(model: String, request: ChatRequest) = mesh.chat(name(model), request)
    override fun chatStream(model: String, request: ChatRequest) = mesh.chatStream(name(model), request)
    override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean) =
        mesh.transcribe(name(model), wav, language, timestamps)
    override suspend fun speak(model: String, text: String, voice: String?, speed: Float) =
        mesh.speak(name(model), text, voice, speed)
    override suspend fun resetSession(session: String) = mesh.resetSession(session)
    override suspend fun deviceInfo() = mesh.deviceInfo()
    override fun events() = local.stream()
    override fun close() = mesh.close()
}

object ModelRefs {
    /** A reference's model name: without its version or digest (`pocket-tts-en@v1` → `pocket-tts-en`). */
    fun name(ref: String) = ref.substringBefore('#').substringBefore('@')

    /** The unified catalog's references by id (entries without one are left out). */
    fun of(entries: List<com.bitlakelab.cavchat.catalog.CatalogEntry>): Map<String, String> =
        entries.mapNotNull { e -> e.ref?.let { e.id to it } }.toMap()
}

/**
 * [this] `ensure` flow, also reported to [local]: its progress as [RuntimeEvent.Pull] (`load` is
 * not a download step), its end as [RuntimeEvent.PullDone] and a new [RuntimeEvent.Installed], or
 * its failure as [RuntimeEvent.PullError].
 */
internal fun Flow<EnsureEvent>.reported(model: String, local: LocalRuntimeEvents): Flow<EnsureEvent> = flow {
    try {
        collect { ev ->
            when (ev) {
                is EnsureEvent.Progress -> if (ev.phase in RuntimeEvent.PHASES) local.emit(RuntimeEvent.Pull(model, ev.phase, ev.done, ev.total))
                is EnsureEvent.Ready -> {
                    local.emit(RuntimeEvent.PullDone(model, ev.manifestId))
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
        local.emit(RuntimeEvent.PullError(model, (t as? com.bitlakelab.cavs.mesh.CavsMeshException)?.code ?: "internal_error", t.message ?: "failed"))
        throw t
    }
}
