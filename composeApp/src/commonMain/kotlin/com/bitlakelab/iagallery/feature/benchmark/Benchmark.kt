package com.bitlakelab.iagallery.feature.benchmark

import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.Device
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.engine.MeshClient
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * What a benchmark measures and how: Gallery's Benchmark screen (accelerator, prefill tokens,
 * decode tokens, runs), plus what a script needs to repeat a run exactly. Launch keys are
 * `bench-<field>` (docs/BENCHMARK.md).
 */
@Serializable
data class BenchmarkSettings(
    /** The catalog id of the model. */
    val model: String? = null,
    /** `auto`, `cpu` or `gpu`. */
    val backend: String = "gpu",
    /** Prompt lengths in tokens; 128, 512 and 1024 are the shared prompts of `benchmarks/prompts`. */
    val prefill: List<Int> = listOf(128),
    /** Tokens to generate (`max_tokens`); the prompts ask for a long answer. */
    val decode: Int = 128,
    val runs: Int = 3,
    /** Runs before the measured ones, per length, not counted. */
    val warmup: Int = 0,
    /** Load the model again before every run, as Gallery does, to time the load each time. */
    val reload: Boolean = true,
    val threads: Int? = null,
    val context: Int = 4096,
    /** The runtime's kept conversations; 0 so that no run reuses the previous one's prompt. */
    val sessions: Int = 0,
    /** Where to write a copy of the result, besides the app's own folder. */
    val out: String? = null,
    /** Close the app once the result is written. */
    val exit: Boolean = false,
    /** The run's id: the result file's name. A timestamp when not given. */
    val id: String? = null,
) {
    val device: Device get() = when (backend.lowercase()) {
        "cpu" -> Device.Cpu
        "auto" -> Device.Auto
        else -> Device.Gpu
    }

    fun ensureOptions() = EnsureOptions(
        engine = "native",
        device = device,
        threads = threads?.takeIf { it > 0 },
        context = context,
        engineArgs = mapOf("sessions" to sessions.toString()),
    )

    companion object {
        /** From launch values: `bench-backend=cpu`, `bench-prefill=128,512,1024`, ... */
        fun fromLaunch(values: Map<String, String>, modelId: String?): BenchmarkSettings {
            fun v(k: String) = values["bench-$k"]?.trim()?.takeIf { it.isNotEmpty() }
            fun flag(k: String, default: Boolean) = v(k)?.lowercase()?.let { it in setOf("1", "true", "yes") } ?: default
            val d = BenchmarkSettings()
            return BenchmarkSettings(
                model = v("model") ?: modelId,
                backend = v("backend")?.lowercase()?.takeIf { it in setOf("auto", "cpu", "gpu") } ?: d.backend,
                prefill = v("prefill")?.let(::parseLengths)?.takeIf { it.isNotEmpty() } ?: d.prefill,
                decode = v("decode")?.toIntOrNull()?.coerceIn(1, 8192) ?: d.decode,
                runs = v("runs")?.toIntOrNull()?.coerceIn(1, 100) ?: d.runs,
                warmup = v("warmup")?.toIntOrNull()?.coerceIn(0, 20) ?: d.warmup,
                reload = flag("reload", d.reload),
                threads = v("threads")?.toIntOrNull(),
                context = v("context")?.toIntOrNull()?.coerceIn(256, 131072) ?: d.context,
                sessions = v("sessions")?.toIntOrNull()?.coerceAtLeast(0) ?: d.sessions,
                out = v("out"),
                exit = flag("exit", false),
                id = v("id")?.filter { it.isLetterOrDigit() || it in "-_." },
            )
        }

        fun parseLengths(text: String): List<Int> =
            text.split(',', ' ', ';').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..65536 }
    }
}

/** The user message of one length, and where it comes from. */
data class BenchmarkPrompt(val tokens: Int, val text: String, val source: String, val exact: Boolean) {
    val sha256: String get() = Sha256.hex(text.encodeToByteArray())
}

/**
 * The prompts: for 128, 512 and 1024 tokens the shared files of `benchmarks/prompts/perf` (exact
 * counts with Gemma 4's tokenizer, also used by the SDK-level runner); other lengths take a prefix
 * of the same passage with the same instruction, about [CHARS_PER_TOKEN] characters a token, and
 * the result reports how many tokens the engine read.
 */
object BenchmarkPrompts {
    const val INSTRUCTION = "\n\nUsing only the notes above, write a detailed report for the town newsletter. " +
        "Retell the work in order, explain why each repair was needed and how it was done, " +
        "and finish with a paragraph about what still has to be checked. " +
        "Write at least five paragraphs."
    val EXACT = listOf(128, 512, 1024)
    private const val CHARS_PER_TOKEN = 4.7
    private const val INSTRUCTION_TOKENS = 48

    fun resource(tokens: Int) = "files/benchmark/p$tokens.txt"
    const val PASSAGE = "files/benchmark/passage.txt"

    /** [read] gives a bundled file's bytes. */
    suspend fun load(tokens: Int, read: suspend (String) -> ByteArray): BenchmarkPrompt =
        if (tokens in EXACT) {
            BenchmarkPrompt(tokens, read(resource(tokens)).decodeToString().trimEnd('\n'), "perf/p$tokens.txt", exact = true)
        } else {
            approximate(tokens, read(PASSAGE).decodeToString())
        }

    fun approximate(tokens: Int, passage: String): BenchmarkPrompt {
        val chars = ((tokens - INSTRUCTION_TOKENS).coerceAtLeast(4) * CHARS_PER_TOKEN).toInt()
        val source = buildString { while (length < chars + 64) append(passage.trim()).append("\n\n") }
        var cut = source.take(chars)
        val space = cut.lastIndexOfAny(charArrayOf(' ', '\n'))
        if (space > chars / 2) cut = cut.take(space)
        return BenchmarkPrompt(tokens, cut.trimEnd() + INSTRUCTION, "passage prefix (~$tokens tokens)", exact = false)
    }
}

@Serializable
data class Stat(val avg: Double, val median: Double, val min: Double, val max: Double, val n: Int) {
    companion object {
        fun of(values: List<Double>): Stat? {
            if (values.isEmpty()) return null
            val s = values.sorted()
            val mid = s.size / 2
            val median = if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2
            return Stat(s.average(), median, s.first(), s.last(), s.size)
        }
    }
}

/** A model load: the runtime's `ensure`, timed by the app ([wallMs]) and by the runtime ([loadMs]). */
@Serializable
data class LoadRecord(
    val wallMs: Long,
    val loadMs: Long,
    val engine: String,
    val device: String,
    val bytesFetched: Long = 0,
    val offline: Boolean = false,
    val manifestId: String = "",
)

/** One request. Engine figures come from the runtime's timings; `wall_*` from the streamed text. */
@Serializable
data class RunRecord(
    val warmup: Boolean,
    val load: LoadRecord? = null,
    val ttftMs: Long,
    val prefillMs: Long,
    val prefillTps: Double,
    val decodeMs: Long,
    val decodeTps: Double,
    val promptTokens: Int,
    val completionTokens: Int,
    val reusedTokens: Int,
    val latencyMs: Long,
    val wallTtftMs: Long,
    val wallDecodeTps: Double,
    val finishReason: String,
    val engine: String,
    val device: String,
)

/** The runs of one prompt length, and their summary over the measured (not warm-up) runs. */
@Serializable
data class LengthResult(
    val prefillTokens: Int,
    val prompt: String,
    val exactPrompt: Boolean,
    val promptSha256: String,
    val promptCharacters: Int,
    val runs: List<RunRecord> = emptyList(),
    val summary: Map<String, Stat> = emptyMap(),
)

@Serializable
data class AppInfo(val packageName: String, val client: String, val runtime: String)

@Serializable
data class PlatformInfo(
    val os: String,
    val description: String,
    val emulator: Boolean,
    val ramBytes: Long,
    val peakRssBytes: Long? = null,
    val runtimeDevice: JsonElement? = null,
)

@Serializable
data class ModelRecord(val id: String, val name: String, val ref: String, val catalogBytes: Long, val bytesOnDisk: Long? = null)

/** What a benchmark run writes: `benchmarks/<id>.json` in the app's folder (docs/BENCHMARK.md). */
@Serializable
data class BenchmarkResult(
    val format: String = FORMAT,
    val id: String,
    /** `running`, `done`, `failed` or `cancelled`. */
    val status: String,
    val error: String? = null,
    val startedAt: String,
    val endedAt: String? = null,
    val app: AppInfo,
    val platform: PlatformInfo,
    val model: ModelRecord,
    val settings: BenchmarkSettings,
    /** The first `ensure`: download (when needed) and load. */
    val prepare: LoadRecord? = null,
    val results: List<LengthResult> = emptyList(),
) {
    val finished: Boolean get() = status != STATUS_RUNNING

    companion object {
        const val FORMAT = "iagallery-benchmark/1"
        const val STATUS_RUNNING = "running"
        const val STATUS_DONE = "done"
        const val STATUS_FAILED = "failed"
        const val STATUS_CANCELLED = "cancelled"

        @OptIn(ExperimentalSerializationApi::class)
        val json = Json {
            namingStrategy = JsonNamingStrategy.SnakeCase
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = true
        }

        /** Summaries kept per length, by the names the result file uses. */
        fun summarize(runs: List<RunRecord>): Map<String, Stat> {
            val measured = runs.filter { !it.warmup }
            return buildMap {
                fun put(name: String, values: List<Double>) { Stat.of(values)?.let { put(name, it) } }
                put("prefill_tps", measured.map { it.prefillTps }.filter { it > 0 })
                put("decode_tps", measured.map { it.decodeTps }.filter { it > 0 })
                put("ttft_ms", measured.map { it.ttftMs.toDouble() })
                put("wall_ttft_ms", measured.map { it.wallTtftMs.toDouble() })
                put("wall_decode_tps", measured.map { it.wallDecodeTps }.filter { it > 0 })
                put("latency_ms", measured.map { it.latencyMs.toDouble() })
                put("load_ms", measured.mapNotNull { it.load?.loadMs?.toDouble() })
                put("completion_tokens", measured.map { it.completionTokens.toDouble() })
            }
        }

        fun newId(now: kotlin.time.Instant = Clock.System.now()): String =
            now.toString().substringBefore('.').replace("-", "").replace(":", "").removeSuffix("Z")
    }
}

/** Progress of a run: what is being done and the result so far. */
data class BenchmarkProgress(val step: String, val done: Int, val total: Int, val result: BenchmarkResult)

/**
 * Runs a benchmark on [client]: one `ensure` (download if missing, load), then for each length
 * the warm-up and measured runs, each optionally after loading the model again. Every request is
 * greedy, without a session, with the model's chat template and `max_tokens = decode`; the model
 * is loaded with `engine_args.sessions = 0`, so no run reuses a previous prompt. The model is
 * unloaded at the end, so the app's screens load it again with their own settings.
 */
class BenchmarkRunner(
    private val client: MeshClient,
    private val platform: Platform,
    private val now: () -> kotlin.time.Instant = { Clock.System.now() },
) {
    fun run(
        entry: CatalogEntry,
        settings: BenchmarkSettings,
        prompts: List<BenchmarkPrompt>,
        id: String,
    ): Flow<BenchmarkProgress> = flow {
        val runtimeDevice = runCatching { BenchmarkResult.json.parseToJsonElement(client.deviceInfo().rawJson) }.getOrNull()
        var result = BenchmarkResult(
            id = id,
            status = BenchmarkResult.STATUS_RUNNING,
            startedAt = now().toString(),
            app = AppInfo("com.bitlakelab.iagallery", client.kind, client.runtimeVersion),
            platform = PlatformInfo(
                platform.os.name.lowercase(), platform.description, platform.isEmulator, platform.totalRamBytes,
                runtimeDevice = runtimeDevice,
            ),
            model = ModelRecord(entry.id, entry.displayName, entry.model, entry.bytes),
            settings = settings.copy(id = id),
            results = prompts.map {
                LengthResult(it.tokens, it.source, it.exact, it.sha256, it.text.length)
            },
        )
        val perLength = settings.warmup + settings.runs
        val total = 1 + prompts.size * perLength
        var done = 0
        emit(BenchmarkProgress("Loading ${entry.displayName}", done, total, result))
        runCatching { client.unload(entry.model) }
        val prepare = load(entry, settings) { phase, d, t ->
            val pct = if (t > 0) " ${d * 100 / t}%" else ""
            emit(BenchmarkProgress("${phaseLabel(phase)}$pct", done, total, result))
        }
        val bytesOnDisk = runCatching {
            client.installed().firstOrNull { it.model.substringBefore('@') == entry.model.substringBefore('@') }?.bytesOnDisk
        }.getOrNull()
        result = result.copy(prepare = prepare, model = result.model.copy(bytesOnDisk = bytesOnDisk))
        done++
        try {
            prompts.forEachIndexed { li, prompt ->
                repeat(perLength) { i ->
                    val warm = i < settings.warmup
                    val label = if (warm) "warm-up ${i + 1}/${settings.warmup}" else "run ${i - settings.warmup + 1}/${settings.runs}"
                    var reload: LoadRecord? = null
                    if (settings.reload) {
                        emit(BenchmarkProgress("Prefill ${prompt.tokens} · $label · loading", done, total, result))
                        runCatching { client.unload(entry.model) }
                        reload = load(entry, settings) { _, _, _ -> }
                    }
                    emit(BenchmarkProgress("Prefill ${prompt.tokens} · $label", done, total, result))
                    val run = request(entry, settings, prompt, warm).copy(load = reload)
                    val runs = result.results[li].runs + run
                    result = result.copy(
                        results = result.results.toMutableList().also {
                            it[li] = it[li].copy(runs = runs, summary = BenchmarkResult.summarize(runs))
                        },
                    )
                    done++
                    emit(BenchmarkProgress("Prefill ${prompt.tokens} · $label · done", done, total, result))
                }
            }
        } finally {
            runCatching { client.unload(entry.model) }
        }
        result = result.copy(
            status = BenchmarkResult.STATUS_DONE,
            endedAt = now().toString(),
            platform = result.platform.copy(peakRssBytes = platform.peakMemoryBytes()),
        )
        emit(BenchmarkProgress("Done", total, total, result))
    }

    private suspend fun load(
        entry: CatalogEntry,
        settings: BenchmarkSettings,
        progress: suspend (String, Long, Long) -> Unit,
    ): LoadRecord {
        val start = TimeSource.Monotonic.markNow()
        var ready: EnsureEvent.Ready? = null
        client.ensure(entry.model, settings.ensureOptions()).collect { ev ->
            when (ev) {
                is EnsureEvent.Progress -> progress(ev.phase, ev.done, ev.total)
                is EnsureEvent.Ready -> ready = ev
            }
        }
        val r = ready ?: error("the runtime did not load ${entry.model}")
        return LoadRecord(start.elapsedNow().inWholeMilliseconds, r.loadMs, r.engine, r.device, r.bytesFetched, r.offline, r.manifestId)
    }

    private suspend fun request(entry: CatalogEntry, settings: BenchmarkSettings, prompt: BenchmarkPrompt, warmup: Boolean): RunRecord {
        val request = ChatRequest(
            messages = listOf(ChatMessage(Role.User, listOf(Part.Text(prompt.text)))),
            temperature = 0f,
            maxTokens = settings.decode,
            reasoning = false,
        )
        val start = TimeSource.Monotonic.markNow()
        var firstMs = -1L
        var response: com.bitlakelab.cavs.mesh.ChatResponse? = null
        client.chatStream(entry.model, request).collect { ev ->
            when (ev) {
                is com.bitlakelab.cavs.mesh.ChatEvent.Delta -> if (firstMs < 0 && ev.text.isNotEmpty()) firstMs = start.elapsedNow().inWholeMilliseconds
                is com.bitlakelab.cavs.mesh.ChatEvent.Done -> response = ev.response
            }
        }
        val latency = start.elapsedNow().inWholeMilliseconds
        val r = response ?: error("no response")
        val t = r.timings
        val wallFirst = if (firstMs >= 0) firstMs else latency
        val decodeWindow = (latency - wallFirst).coerceAtLeast(1)
        return RunRecord(
            warmup = warmup,
            ttftMs = if (t.ttftMs > 0) t.ttftMs else wallFirst,
            prefillMs = t.prefillMs,
            prefillTps = t.prefillTps,
            decodeMs = t.decodeMs,
            decodeTps = t.decodeTps,
            promptTokens = r.promptTokens,
            completionTokens = r.completionTokens,
            reusedTokens = t.reusedTokens,
            latencyMs = latency,
            wallTtftMs = wallFirst,
            wallDecodeTps = if (r.completionTokens > 1) (r.completionTokens - 1) * 1000.0 / decodeWindow else 0.0,
            finishReason = r.finishReason,
            engine = r.engine,
            device = r.device,
        )
    }

    private fun phaseLabel(phase: String) = when (phase) {
        "fetch" -> "Downloading"
        "verify" -> "Verifying"
        "load" -> "Loading"
        else -> phase.replaceFirstChar { it.uppercase() }
    }
}

/**
 * The results on disk: `<data dir>/benchmarks/<id>.json`, the same as `latest.json`, a copy in the
 * platform's export folder (Android: the app's external files, readable over adb without root)
 * and at the run's `out` path when given. Files are written whole and moved into place, so a
 * reader never sees half a file.
 */
class BenchmarkStore(private val platform: Platform) {
    val dir: String get() = Files.join(platform.dataDir, "benchmarks")
    val exportDir: String? get() = platform.exportDir?.let { Files.join(it, "benchmarks") }

    fun save(result: BenchmarkResult) {
        val text = BenchmarkResult.json.encodeToString(BenchmarkResult.serializer(), result)
        val targets = buildList {
            add(dir)
            exportDir?.let(::add)
        }
        targets.forEach { d ->
            runCatching {
                Files.mkdirs(d)
                write(Files.join(d, "${result.id}.json"), text)
                write(Files.join(d, LATEST), text)
            }
        }
        result.settings.out?.let { out -> runCatching { write(out, text) } }
    }

    private fun write(path: String, text: String) {
        val tmp = "$path.tmp"
        Files.writeText(tmp, text)
        Files.move(tmp, path)
    }

    fun list(): List<BenchmarkResult> =
        Files.list(dir).filter { it.endsWith(".json") && it.substringAfterLast('/') != LATEST }
            .mapNotNull { read(it) }
            .sortedByDescending { it.startedAt }

    fun read(path: String): BenchmarkResult? = Files.readText(if ('/' in path) path else Files.join(dir, path))?.let {
        runCatching { BenchmarkResult.json.decodeFromString(BenchmarkResult.serializer(), it) }.getOrNull()
    }

    fun delete(id: String) {
        Files.delete(Files.join(dir, "$id.json"))
        exportDir?.let { Files.delete(Files.join(it, "$id.json")) }
    }

    fun pathOf(id: String) = Files.join(dir, "$id.json")

    companion object {
        const val LATEST = "latest.json"

        fun failed(r: BenchmarkResult, t: Throwable, now: kotlin.time.Instant = Clock.System.now()) = r.copy(
            status = if (t is CancellationException) BenchmarkResult.STATUS_CANCELLED else BenchmarkResult.STATUS_FAILED,
            error = if (t is CancellationException) null else com.bitlakelab.iagallery.models.ModelManager.describe(t),
            endedAt = now.toString(),
        )
    }
}
