package com.bitlakelab.iagallery.engine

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
}

/** The real runtime: a thin pass-through to the SDK. */
class SdkMeshClient(private val mesh: CavsMesh) : MeshClient {
    override val kind = "cavs-mesh"
    override val runtimeVersion: String get() = CavsMesh.runtimeVersion

    override suspend fun catalog() = mesh.catalog()
    override fun ensure(model: String, options: EnsureOptions) = mesh.ensure(model, options)
    override suspend fun installed() = mesh.installed()
    override suspend fun remove(model: String) = mesh.remove(model)
    override suspend fun unload(model: String) = mesh.unload(model)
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
    override fun close() = mesh.close()
}
