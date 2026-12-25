package com.bitlakelab.cavs.mesh

import kotlinx.coroutines.flow.Flow

// A stand-in for the cavs-kmp SDK (Bit-Lake-Lab/cavs-kmp docs/API.md §2) used while the SDK is not
// available to this build (gradle.properties `cavchat.sdk=shim`). It has the SDK's types and
// signatures; opening the runtime fails, so the app falls back to its demo engine.
// Build with `-Pcavchat.sdk=composite` or `-Pcavchat.sdk=maven` to use the real SDK instead.

class CavsMesh private constructor() : AutoCloseable {
    companion object {
        fun open(config: MeshConfig): CavsMesh =
            throw CavsMeshException("MESH-E-UNAVAILABLE", "this build has no CAVS Mesh runtime (cavchat.sdk=shim)")
        val runtimeVersion: String get() = "unavailable"
    }

    suspend fun catalog(): List<RemoteModel> = unavailable()
    suspend fun sourcesCatalog(): SourcesCatalog = unavailable()
    suspend fun licenseText(id: String): String? = unavailable()
    suspend fun readTextFile(key: String): String = unavailable()
    fun ensure(model: String, options: EnsureOptions = EnsureOptions()): Flow<EnsureEvent> = unavailable()
    fun update(model: String, options: EnsureOptions = EnsureOptions()): Flow<EnsureEvent> = ensure(model, options.copy(update = true))
    suspend fun installed(): List<InstalledModel> = unavailable()
    suspend fun remove(model: String): Long = unavailable()
    suspend fun unload(model: String): Unit = unavailable()
    suspend fun chat(model: String, request: ChatRequest): ChatResponse = unavailable()
    fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> = unavailable()
    suspend fun embed(model: String, inputs: List<String>): List<FloatArray> = unavailable()
    suspend fun embedParts(model: String, inputs: List<Part>): List<FloatArray> = unavailable()
    suspend fun transcribe(model: String, wav: ByteArray, language: String? = null, timestamps: Boolean = false): Transcript = unavailable()
    suspend fun speak(model: String, text: String, voice: String? = null, speed: Float = 1f): Speech = unavailable()
    suspend fun segment(model: String, image: Part.Image, points: List<Point>): Mask = unavailable()
    @kotlin.jvm.JvmName("segmentStrokes")
    suspend fun segment(model: String, image: Part.Image, strokes: List<Stroke>): Mask = unavailable()
    suspend fun resetSession(session: String): Unit = unavailable()
    suspend fun deviceInfo(): DeviceInfo = unavailable()
    override fun close() {}

    private fun unavailable(): Nothing = throw CavsMeshException("MESH-E-UNAVAILABLE", "no runtime")
}

data class MeshConfig(
    val dataDir: String,
    val source: String,
    val token: String? = null,
    val requires: List<String> = emptyList(),
    val catalog: String? = null,
)

data class SourcesCatalog(
    val serial: Long,
    val offline: Boolean,
    val importer: Int,
    val models: List<CatalogModel>,
    val json: String,
    /** What the runtime does (`sources`, `range-install`, `ollama-tensors`, `ollama-quant`…). */
    val features: List<String> = emptyList(),
)

data class CatalogModel(
    val id: String,
    val name: String,
    val kind: String,
    val version: Long,
    val installed: Boolean,
    val installedVersion: Long?,
    val updateAvailable: Boolean,
    val retired: Boolean,
    val publisher: String,
    val sizeBytes: Long,
    val importerMin: Int,
    val license: String?,
    val json: String,
    /** What updating it downloads (SOURCES.md §9); null with no update or when the runtime cannot say. */
    val updateBytes: Long? = null,
    /** The runtime features this version needs. */
    val requires: List<String> = emptyList(),
    /** What of [requires] this runtime lacks: empty when it installs. */
    val missingFeatures: List<String> = emptyList(),
    /** The installed version was converted by an importer older than [importerMin]: `ensure` converts it again. */
    val reconvert: Boolean = false,
    /** With [reconvert]: what converting it again downloads here; `0` from what the device holds. */
    val reconvertBytes: Long? = null,
) {
    /** This runtime installs it: nothing of [requires] is missing and it is not retired. */
    val installable: Boolean get() = missingFeatures.isEmpty() && !retired
}

enum class Device { Auto, Cpu, Gpu }

data class EnsureOptions(
    val engine: String = "native",
    val device: Device = Device.Auto,
    val threads: Int? = null,
    val context: Int? = null,
    val engineArgs: Map<String, String> = emptyMap(),
    val update: Boolean = false,
)

sealed interface EnsureEvent {
    data class Progress(val phase: String, val done: Long, val total: Long) : EnsureEvent
    data class Ready(
        val model: String,
        val manifestId: String,
        val bytesFetched: Long,
        val offline: Boolean,
        val engine: String,
        val device: String = "",
        val loadMs: Long = 0,
    ) : EnsureEvent
}

data class RemoteModel(
    val name: String,
    val version: String,
    val manifestId: String,
    val bytes: Long,
    val format: String,
    val labels: Map<String, String> = emptyMap(),
) {
    val reference: String get() = "$name@$version"
}

data class InstalledModel(
    val model: String,
    val manifestId: String,
    val bytesOnDisk: Long,
    val loaded: Boolean,
    val catalogVersion: Long? = null,
    val reference: String? = null,
    /** The importer that converted it (`0`: not converted on the device). */
    val importer: Int = 0,
)

data class DeviceInfo(
    val version: String,
    val engines: List<String>,
    val cpu: CpuInfo,
    val gpus: List<GpuInfo>,
    val memory: MemoryInfo,
    val rawJson: String,
    /** The runtime's importer version. */
    val importer: Int = 0,
    /** What the runtime does, as `serve`'s `/v1/status` says it. */
    val features: List<String> = emptyList(),
)

data class CpuInfo(val arch: String, val cores: Int, val features: List<String>)
data class GpuInfo(val name: String, val backend: String, val memory: Long)
data class MemoryInfo(val total: Long, val available: Long)

data class ChatRequest(
    val messages: List<ChatMessage>,
    val tools: List<ToolSpec> = emptyList(),
    val temperature: Float? = null,
    val topP: Float? = null,
    val topK: Int? = null,
    val maxTokens: Int? = null,
    val seed: Long? = null,
    val stop: List<String> = emptyList(),
    val session: String? = null,
    val reasoning: Boolean = false,
    val minP: Float? = null,
    /** Penalties left null are the catalog entry's (its `sampling`), else none. */
    val repetitionPenalty: Float? = null,
    val presencePenalty: Float? = null,
    val frequencyPenalty: Float? = null,
    val repeatLastN: Int? = null,
    /** The most tokens a thinking model thinks before it answers; null: the catalog entry's, else the engine's. */
    val reasoningBudget: Int? = null,
)

data class ChatMessage(
    val role: Role,
    val parts: List<Part>,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
) {
    companion object {
        fun system(text: String) = ChatMessage(Role.System, listOf(Part.Text(text)))
        fun user(text: String) = ChatMessage(Role.User, listOf(Part.Text(text)))
        fun assistant(text: String) = ChatMessage(Role.Assistant, listOf(Part.Text(text)))
        fun tool(toolCallId: String, result: String) =
            ChatMessage(Role.Tool, listOf(Part.Text(result)), toolCallId = toolCallId)
    }
}

enum class Role { System, User, Assistant, Tool }

sealed interface Part {
    data class Text(val text: String) : Part
    class Image(val bytes: ByteArray, val mime: String, val detail: ImageDetail = ImageDetail.Auto) : Part
    class Audio(val wav: ByteArray) : Part
}

data class ToolSpec(val name: String, val description: String, val parametersJson: String)

data class ToolCall(val id: String, val name: String, val argumentsJson: String)

sealed interface ChatEvent {
    data class Delta(val text: String) : ChatEvent
    data class Done(val response: ChatResponse) : ChatEvent
}

data class ChatResponse(
    val text: String,
    val reasoning: String?,
    val toolCalls: List<ToolCall>,
    val finishReason: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val timings: Timings,
    val engine: String,
    val device: String,
    val rawJson: String,
)

enum class ImageDetail { Auto, Low, High }

data class Timings(
    val loadMs: Long,
    val prefillMs: Long,
    val ttftMs: Long,
    val decodeMs: Long,
    val prefillTps: Double,
    val decodeTps: Double,
    val reusedTokens: Int,
    val imageMs: Long = 0,
    val audioMs: Long = 0,
)

class CavsMeshException(val code: String, message: String) : RuntimeException(message)

data class Transcript(val text: String, val segments: List<Segment>, val words: List<Segment> = emptyList())
data class Segment(val startMs: Long, val endMs: Long, val text: String)
class Speech(val wav: ByteArray, val sampleRate: Int, val voices: List<String>)
data class Point(val x: Float, val y: Float)
enum class Brush { Positive, Negative, Lasso }
data class Stroke(val points: List<Point>, val brush: Brush = Brush.Positive)
class Mask(val width: Int, val height: Int, val alpha: ByteArray, val coverage: Float = 0f)
