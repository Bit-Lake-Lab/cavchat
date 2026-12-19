package com.bitlakelab.cavchat.engine

import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.CpuInfo
import com.bitlakelab.cavs.mesh.DeviceInfo
import com.bitlakelab.cavs.mesh.MemoryInfo
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavs.mesh.Mask
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Point
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.cavs.mesh.Segment
import com.bitlakelab.cavs.mesh.Speech
import com.bitlakelab.cavs.mesh.Timings
import com.bitlakelab.cavs.mesh.ToolCall
import com.bitlakelab.cavs.mesh.ToolSpec
import com.bitlakelab.cavs.mesh.Transcript
import com.bitlakelab.cavchat.media.Wav
import com.bitlakelab.cavchat.platform.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.math.sqrt
import kotlin.time.TimeSource

/**
 * An engine with no model: it "downloads" instantly, answers with canned text streamed word by
 * word, embeds by hashing words, and so on. It keeps the whole app usable where the runtime is
 * missing, and gives tests something deterministic. Nothing it says comes from a model.
 */
class DemoMeshClient(
    private val stateFile: String?,
    private val tokenDelayMs: Long = 18,
    private val stepDelayMs: Long = 40,
) : MeshClient {
    override val kind = "demo"
    override val runtimeVersion = "demo"

    private val lock = Mutex()
    private val installedNames = (stateFile?.let { Files.readText(it) }
        ?.let { runCatching { Json.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull() }
        ?: emptyList()).toMutableSet()
    private val loaded = mutableSetOf<String>()

    private suspend fun persist() {
        val f = stateFile ?: return
        runCatching { Files.writeText(f, Json.encodeToString(ListSerializer(String.serializer()), installedNames.toList())) }
    }

    override suspend fun catalog(): List<RemoteModel> = emptyList()

    private val local = LocalRuntimeEvents { installed() }

    override fun events(): Flow<RuntimeEvent> = local.stream()

    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = demoEnsure(model).reported(model, local)

    private fun demoEnsure(model: String): Flow<EnsureEvent> = flow {
        val already = lock.withLock { model in installedNames }
        emit(EnsureEvent.Progress("resolve", 0, 1))
        var fetched = 0L
        if (!already) {
            val total = DEMO_BYTES
            for (i in 1..STEPS) {
                delay(stepDelayMs)
                fetched = total * i / STEPS
                emit(EnsureEvent.Progress("fetch", fetched, total))
            }
            emit(EnsureEvent.Progress("verify", 1, 1))
            emit(EnsureEvent.Progress("materialize", 1, 1))
        }
        emit(EnsureEvent.Progress("load", 0, 1))
        delay(stepDelayMs)
        lock.withLock {
            installedNames += model
            loaded += model
            persist()
        }
        emit(EnsureEvent.Ready(model, "demo-" + model.hashCode().toUInt().toString(16), fetched, already, "demo", "cpu", stepDelayMs))
    }

    override suspend fun installed(): List<InstalledModel> = lock.withLock {
        installedNames.map { InstalledModel(it, "demo-" + it.hashCode().toUInt().toString(16), DEMO_BYTES, it in loaded) }
    }

    override suspend fun remove(model: String): Long = lock.withLock {
        val removed = installedNames.remove(model)
        loaded -= model
        persist()
        if (removed) DEMO_BYTES else 0L
    }.also { local.installedChanged() }

    override suspend fun unload(model: String) {
        lock.withLock { loaded -= model }
        local.installedChanged()
    }

    override suspend fun chat(model: String, request: ChatRequest): ChatResponse =
        (chatStream(model, request).last() as ChatEvent.Done).response

    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> = flow {
        val start = TimeSource.Monotonic.markNow()
        val promptTokens = request.messages.sumOf { m -> m.parts.sumOf { p -> if (p is Part.Text) p.text.split(' ').size else 256 } }
        val last = request.messages.lastOrNull()
        val toolCalls = if (request.tools.isNotEmpty() && last?.role == Role.User) pickTool(request.tools, last) else emptyList()
        delay(stepDelayMs)
        val ttft = start.elapsedNow().inWholeMilliseconds
        val reasoning = if (request.reasoning) "The user asked something; this demo engine has no model, so it explains that." else null
        val text = if (toolCalls.isNotEmpty()) "" else reply(request)
        var completion = 0
        val maxTokens = request.maxTokens ?: Int.MAX_VALUE
        var finish = "stop"
        for (word in words(text)) {
            if (completion >= maxTokens) { finish = "length"; break }
            delay(tokenDelayMs)
            emit(ChatEvent.Delta(word))
            completion++
        }
        if (toolCalls.isNotEmpty()) finish = "tool_calls"
        val total = start.elapsedNow().inWholeMilliseconds
        val decodeMs = (total - ttft).coerceAtLeast(1)
        val response = ChatResponse(
            text = words(text).take(completion).joinToString(""),
            reasoning = reasoning,
            toolCalls = toolCalls,
            finishReason = finish,
            promptTokens = promptTokens,
            completionTokens = completion,
            timings = Timings(
                loadMs = 0, prefillMs = ttft, ttftMs = ttft, decodeMs = decodeMs,
                prefillTps = promptTokens * 1000.0 / ttft.coerceAtLeast(1),
                decodeTps = completion * 1000.0 / decodeMs, reusedTokens = 0,
            ),
            engine = "demo", device = "cpu", rawJson = "{}",
        )
        emit(ChatEvent.Done(response))
    }

    private fun reply(request: ChatRequest): String {
        val last = request.messages.lastOrNull()
        if (last?.role == Role.Tool) return "Done: " + last.parts.filterIsInstance<Part.Text>().joinToString(" ") { it.text }.take(200)
        val said = last?.parts?.filterIsInstance<Part.Text>()?.joinToString(" ") { it.text }.orEmpty().trim()
        val images = last?.parts?.count { it is Part.Image } ?: 0
        val audio = last?.parts?.count { it is Part.Audio } ?: 0
        val extra = buildString {
            if (images > 0) append(" I was given $images image(s).")
            if (audio > 0) append(" I was given $audio audio clip(s).")
        }
        return "This is the **demo engine**: no model ran.$extra You wrote: \"${said.take(300)}\". " +
            "Pick the CAVS Mesh engine in Settings, with a build that has the runtime, to get real answers."
    }

    /** Calls the tool whose name or description shares the most words with the user's text. */
    private fun pickTool(tools: List<ToolSpec>, last: ChatMessage): List<ToolCall> {
        val said = last.parts.filterIsInstance<Part.Text>().joinToString(" ") { it.text }.lowercase()
        val words = said.split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toSet()
        val best = tools.maxByOrNull { t ->
            val tw = (t.name.replace('_', ' ') + " " + t.description).lowercase().split(Regex("[^a-z0-9]+")).toSet()
            tw.count { it in words }
        } ?: return emptyList()
        val score = (best.name.replace('_', ' ') + " " + best.description).lowercase().split(Regex("[^a-z0-9]+")).count { it in words }
        if (score == 0) return emptyList()
        val params = Regex("\"required\"\\s*:\\s*\\[([^\\]]*)]").find(best.parametersJson)?.groupValues?.get(1)
            ?.split(',')?.map { it.trim().trim('"') }?.filter { it.isNotEmpty() } ?: emptyList()
        val args = params.joinToString(",", "{", "}") { "\"$it\":\"${said.replace("\"", "'").take(80)}\"" }
        return listOf(ToolCall("call_demo_1", best.name, args))
    }

    override suspend fun embed(model: String, inputs: List<String>): List<FloatArray> = inputs.map { hashEmbed(it) }

    override suspend fun embedParts(model: String, inputs: List<Part>): List<FloatArray> = inputs.map {
        when (it) {
            is Part.Text -> hashEmbed(it.text)
            is Part.Image -> bytesEmbed(it.bytes)
            is Part.Audio -> bytesEmbed(it.wav)
        }
    }

    override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean): Transcript {
        val ms = Wav.info(wav)?.durationMs ?: 0
        delay(stepDelayMs)
        val text = "(demo transcript of ${ms / 1000.0}s of audio)"
        return Transcript(text, if (timestamps) listOf(Segment(0, ms, text)) else emptyList())
    }

    override suspend fun speak(model: String, text: String, voice: String?, speed: Float): Speech =
        Speech(Wav.silence(300, 24000), 24000, listOf("demo"))

    override suspend fun segment(model: String, image: Part.Image, points: List<Point>): Mask {
        val w = 64; val h = 64
        val c = points.firstOrNull() ?: Point(0.5f, 0.5f)
        val alpha = ByteArray(w * h) { i ->
            val x = (i % w) / w.toFloat(); val y = (i / w) / h.toFloat()
            val d = (x - c.x) * (x - c.x) + (y - c.y) * (y - c.y)
            if (d < 0.04f) 0xff.toByte() else 0
        }
        return Mask(w, h, alpha)
    }

    override suspend fun segmentStrokes(model: String, image: Part.Image, strokes: List<com.bitlakelab.cavs.mesh.Stroke>): Mask =
        segment(model, image, strokes.filter { it.brush != com.bitlakelab.cavs.mesh.Brush.Negative }.flatMap { it.points }.ifEmpty { listOf(Point(0.5f, 0.5f)) }.let { pts ->
            listOf(Point(pts.map { it.x }.average().toFloat(), pts.map { it.y }.average().toFloat()))
        })

    override suspend fun resetSession(session: String) {}

    override suspend fun deviceInfo() = DeviceInfo(
        version = "demo", engines = listOf("demo"), cpu = CpuInfo("unknown", 0, emptyList()),
        gpus = emptyList(), memory = MemoryInfo(0, 0), rawJson = "{}",
    )

    override fun close() {}

    companion object {
        const val DEMO_BYTES = 64L * 1024 * 1024
        private const val STEPS = 16
        const val DIMS = 256

        /** Splits text into words, each keeping its trailing space, so joining them gives the text back. */
        fun words(text: String): List<String> {
            val out = mutableListOf<String>()
            var start = 0
            for (i in text.indices) if (text[i] == ' ') { out += text.substring(start, i + 1); start = i + 1 }
            if (start < text.length) out += text.substring(start)
            return out
        }

        /** Bag of words hashed into [DIMS] signed buckets, L2-normalised. */
        fun hashEmbed(text: String): FloatArray {
            val v = FloatArray(DIMS)
            text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.forEach { w ->
                val stem = if (w.length > 4 && w.endsWith("s")) w.dropLast(1) else w
                val h = stem.hashCode()
                v[(h and 0x7fffffff) % DIMS] += if ((h shr 16) and 1 == 0) 1f else -1f
            }
            return normalize(v)
        }

        fun bytesEmbed(bytes: ByteArray): FloatArray {
            val v = FloatArray(DIMS)
            val step = maxOf(1, bytes.size / 4096)
            var i = 0
            while (i < bytes.size) { v[(i / step) % DIMS] += bytes[i].toFloat(); i += step }
            return normalize(v)
        }

        fun normalize(v: FloatArray): FloatArray {
            val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
            if (n > 0f) for (i in v.indices) v[i] /= n
            return v
        }
    }
}
