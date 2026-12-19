package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavs.mesh.CavsMesh
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.DeviceInfo
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavs.mesh.Mask
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Point
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.cavs.mesh.Speech
import com.bitlakelab.cavs.mesh.Transcript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Every model call the app makes goes through this interface. It is the cavs-kmp SDK's
 * `CavsMesh` (docs/API.md §2), so the app can run on the real runtime ([SdkMeshClient]) or on
 * canned answers ([DemoMeshClient]) for UI work and tests.
 */
interface MeshClient : AutoCloseable {
    /** "cavs-mesh" or "demo". */
    val kind: String
    val runtimeVersion: String

    suspend fun catalog(): List<RemoteModel>
    fun ensure(model: String, options: EnsureOptions = EnsureOptions()): Flow<EnsureEvent>
    suspend fun installed(): List<InstalledModel>
    suspend fun remove(model: String): Long
    suspend fun unload(model: String)
    suspend fun chat(model: String, request: ChatRequest): ChatResponse
    fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent>
    suspend fun embed(model: String, inputs: List<String>): List<FloatArray>
    suspend fun embedParts(model: String, inputs: List<Part>): List<FloatArray>
    suspend fun transcribe(model: String, wav: ByteArray, language: String? = null, timestamps: Boolean = false): Transcript
    suspend fun speak(model: String, text: String, voice: String? = null, speed: Float = 1f): Speech
    suspend fun segment(model: String, image: Part.Image, points: List<Point>): Mask

    /** Magic touch's brushes: positive and negative strokes, or a lasso. */
    suspend fun segmentStrokes(model: String, image: Part.Image, strokes: List<com.bitlakelab.cavs.mesh.Stroke>): Mask
    suspend fun resetSession(session: String)
    suspend fun deviceInfo(): DeviceInfo

    /**
     * What changes in the runtime, whoever changed it (see [RuntimeEvent]): a snapshot first, then
     * every change. Collect it for as long as the screen shows models; it does not end on its own.
     */
    fun events(): Flow<RuntimeEvent>
}

/**
 * The runtime embedded in the app (phones): a thin pass-through to the SDK, which also reports
 * what it does as [RuntimeEvent]s, since nothing else uses its store.
 */
class SdkMeshClient(private val mesh: CavsMesh) : MeshClient {
    override val kind = "cavs-mesh"
    override val runtimeVersion: String get() = CavsMesh.runtimeVersion

    private val local = LocalRuntimeEvents { mesh.installed() }

    override suspend fun catalog() = mesh.catalog()
    override fun ensure(model: String, options: EnsureOptions) = mesh.ensure(model, options).reported(model, local)
    override suspend fun installed() = mesh.installed()
    override suspend fun remove(model: String) = mesh.remove(model).also { local.installedChanged() }
    override suspend fun unload(model: String) = mesh.unload(model).also { local.installedChanged() }
    override suspend fun chat(model: String, request: ChatRequest) = mesh.chat(model, request)
    override fun chatStream(model: String, request: ChatRequest) = mesh.chatStream(model, request)
    override suspend fun embed(model: String, inputs: List<String>) = mesh.embed(model, inputs)
    override suspend fun embedParts(model: String, inputs: List<Part>) = mesh.embedParts(model, inputs)
    override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean) =
        mesh.transcribe(model, wav, language, timestamps)
    override suspend fun speak(model: String, text: String, voice: String?, speed: Float) =
        mesh.speak(model, text, voice, speed)
    override suspend fun segment(model: String, image: Part.Image, points: List<Point>) =
        mesh.segment(model, image, points)
    override suspend fun segmentStrokes(model: String, image: Part.Image, strokes: List<com.bitlakelab.cavs.mesh.Stroke>) =
        mesh.segment(model, image, strokes)
    override suspend fun resetSession(session: String) = mesh.resetSession(session)
    override suspend fun deviceInfo() = mesh.deviceInfo()
    override fun events() = local.stream()
    override fun close() = mesh.close()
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
