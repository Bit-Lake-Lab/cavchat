package com.bitlakelab.cavchat.engine.serve

import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.InstallPhase
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.RuntimeInfo
import com.bitlakelab.cavchat.media.Wav
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.CpuInfo
import com.bitlakelab.cavs.mesh.DeviceInfo
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.GpuInfo
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavs.mesh.MemoryInfo
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.cavs.mesh.Segment
import com.bitlakelab.cavs.mesh.Speech
import com.bitlakelab.cavs.mesh.Timings
import com.bitlakelab.cavs.mesh.Transcript
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import com.bitlakelab.cavchat.catalog.CatalogEntry
import com.bitlakelab.cavchat.engine.LinkAsk
import com.bitlakelab.cavchat.engine.LinkReport
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The model runtime this computer's apps share, `cavs-mesh serve`, as the app's [MeshClient]
 * (cavchat-cloud docs/MODELS.md §3, §4, §6). Models are named by their catalog id. Every call finds
 * serve or starts it through [locator], and finds it again once if it stopped answering (it stops
 * by itself after a while unused).
 *
 * Downloads, removals and the models in memory are the same for every app on the computer, and
 * [events] reports them whoever caused them.
 */
class ServeMeshClient(
    private val locator: ServeLocator,
    private val http: HttpClient,
    private val totalRamBytes: Long = 0,
    /** Serve of API 0 only (no events): how often it is asked what changed. */
    private val pollEvery: Duration = 2.seconds,
    /** Serve below the API this app needs: how often the API-level rule is applied again. */
    private val upgradeEvery: Duration = 30.seconds,
    private val reconnectDelay: Duration = 1.seconds,
) : MeshClient {
    override val kind = "cavs-mesh"
    override val runtimeVersion: String get() = locator.known()?.version ?: "serve"

    /** Serve picks the device for every app that uses it. */
    override val picksDevice = false
    override val ensureLoads = false

    /** The models in memory, as serve said last. */
    @Volatile
    private var residents: Set<String> = emptySet()

    // ---- calls

    private suspend fun <T> call(block: suspend (ServeEndpoint) -> T): T {
        val e = locator.endpoint()
        return try {
            block(e)
        } catch (t: Throwable) {
            if (t is CancellationException || !isUnreachable(t)) throw t
            block(locator.reconnect(e))
        }
    }

    private fun HttpRequestBuilder.auth(e: ServeEndpoint) = bearerAuth(e.token)

    private fun HttpRequestBuilder.long() = timeout {
        requestTimeoutMillis = Long.MAX_VALUE
        socketTimeoutMillis = Long.MAX_VALUE
    }

    private fun HttpRequestBuilder.short() = timeout { requestTimeoutMillis = 30_000 }

    private suspend fun HttpResponse.ok(): HttpResponse {
        if (status.isSuccess()) return this
        throw ServeErrors.from(status.value, runCatching { bodyAsText() }.getOrDefault(""))
    }

    private suspend fun json(e: ServeEndpoint, path: String): JsonObject {
        val r = http.get("${e.url}$path") { auth(e); short() }.ok()
        return Json.parseToJsonElement(r.bodyAsText()) as? JsonObject ?: JsonObject(emptyMap())
    }

    // ---- catalog and models

    /** What serve said it can do last ([runtimeInfo]). */
    @Volatile
    private var info = RuntimeInfo()

    /** Serve's `features` and `importer` (`/v1/status`, SOURCES.md §6); none for a serve without them. */
    override suspend fun runtimeInfo(): RuntimeInfo = call { e ->
        val s = json(e, "/v1/status")
        RuntimeInfo(
            features = (s["features"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet(),
            importer = s.int("importer"),
        ).also { info = it }
    }

    /**
     * The licence text serve reads from [model]'s source (the Ollama licence layer, the Hugging
     * Face licence file): `GET /v1/models/{id}/license`. Null on a serve without model sources,
     * or when the model has none.
     */
    override suspend fun licenseText(model: String): String? {
        if (!info.sources && !runtimeInfo().sources) return null
        return call { e ->
            val r = http.get("${e.url}/v1/models/${model.encodeURLPathPart()}/license") { auth(e); short() }
            if (r.status.value == 404) null else r.ok().bodyAsText()
        }
    }

    /**
     * The catalog as serve has it, plus what is installed: catalog v5 from our backend on a serve
     * with model sources, the hub's unified catalog on an older one.
     */
    override suspend fun hubCatalog(): String = call { e ->
        val r = http.get("${e.url}/v1/catalog") { auth(e); short() }.ok()
        val o = Json.parseToJsonElement(r.bodyAsText()) as? JsonObject ?: throw CavsMeshException("MESH-E-SERVE", "the runtime's catalog is not JSON")
        // the catalog is v4 whether or not the hub's file says so
        val withVersion = if (o["version"] == null) JsonObject(o + ("version" to JsonPrimitive(4))) else o
        withVersion.toString()
    }

    /** `POST /v1/models/resolve`: it reads the page and the files' headers over the network, so it may take a while. */
    override suspend fun resolveLink(ask: LinkAsk): LinkReport = call { e ->
        val r = http.post("${e.url}/v1/models/resolve") {
            auth(e)
            timeout { requestTimeoutMillis = 120_000; socketTimeoutMillis = 120_000 }
            contentType(ContentType.Application.Json)
            setBody(ask.json().toString())
        }.ok()
        LinkReport.parse(r.bodyAsText())
    }

    override suspend fun catalog(): List<RemoteModel> {
        val o = Json.parseToJsonElement(hubCatalog()) as JsonObject
        return (o["models"] as? JsonArray).orEmpty().mapNotNull { m ->
            val obj = m as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val ref = obj.str("ref").orEmpty()
            RemoteModel(
                name = id,
                version = obj.str("installed_version") ?: ref.substringAfter('@', "").substringBefore('#'),
                manifestId = "",
                bytes = obj.long("size_bytes") ?: 0L,
                format = "",
                labels = buildMap {
                    put("ref", ref)
                    obj.str("kind")?.let { put("kind", it) }
                    put("installed", (obj["installed"] as? JsonPrimitive)?.contentOrNull ?: "false")
                    put("update_available", (obj["update_available"] as? JsonPrimitive)?.contentOrNull ?: "false")
                },
            )
        }
    }

    override suspend fun installed(): List<InstalledModel> = call { e -> installedOn(e) }

    private suspend fun installedOn(e: ServeEndpoint): List<InstalledModel> {
        val listed = (json(e, "/v1/models")["data"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        remember(listed)
        return listed.mapNotNull(::installedOf)
    }

    /** The names serve gave the installed models, by id, as it listed them last. */
    @Volatile
    private var names: Map<String, String> = emptyMap()

    /** The installed models that came from a link, by id, as serve listed them last. */
    @Volatile
    private var linked: Map<String, CatalogEntry> = emptyMap()

    private fun remember(listed: List<JsonObject>) {
        names = listed.mapNotNull { o -> o.str("id")?.let { id -> o.str("name")?.let { id to it } } }.toMap()
        linked = listed.mapNotNull(LinkReport::installedEntry).associateBy { it.id }
    }

    override fun installedName(model: String): String? = names[model]
    override fun linkedEntry(model: String): CatalogEntry? = linked[model]

    private fun installedOf(o: JsonObject): InstalledModel? {
        val id = o.str("id") ?: return null
        return InstalledModel(id, o.str("version") ?: o.str("ref").orEmpty(), o.long("size_bytes") ?: 0L, id in residents)
    }

    /**
     * Downloads [model] (a catalog id) into the shared runtime, or joins the download another app
     * started. Ready once installed (with [EnsureArgs.UPDATE], once the catalog's version is):
     * serve loads a model on its first request. Cancelling the flow while it downloads cancels the
     * download (MODELS.md §4: `DELETE`). Devices and threads are serve's to decide.
     */
    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = channelFlow {
        val e = locator.endpoint().let { if (locator.healthy(it)) it else locator.reconnect(it) }
        // converting again keeps the version installed; a plain pull would install the catalog's
        val reconvert = EnsureArgs.RECONVERT in options.engineArgs && EnsureArgs.UPDATE !in options.engineArgs
        if (EnsureArgs.UPDATE !in options.engineArgs && !reconvert) {
            installedOn(e).firstOrNull { it.model == model }?.let {
                send(EnsureEvent.Ready(model, it.manifestId, 0, offline = false, engine = kind, device = "", loadMs = 0))
                return@channelFlow
            }
        }
        val link = options.engineArgs[EnsureArgs.LINK]?.let(::parse)
        var ended = false
        var version: String? = null
        var bytes = 0L
        try {
            http.preparePost("${e.url}/v1/models/pull") {
                auth(e); long()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { link?.forEach { (k, v) -> put(k, v) }; put("model", model); if (reconvert) put("reconvert", true) }.toString())
            }.execute { r ->
                r.ok()
                readSse(r.bodyAsChannel()) { ev ->
                    val o = parse(ev.data)
                    when (ev.event) {
                        "progress" -> {
                            val total = o.long("bytes_total") ?: 0L
                            val p = phase(o.str("phase"))
                            if (total > 0 && p == InstallPhase.FETCH) bytes = total
                            send(EnsureEvent.Progress(p, o.long("bytes_done") ?: 0L, total))
                        }
                        "done" -> {
                            ended = true
                            version = o.str("version")
                        }
                        "error" -> {
                            ended = true
                            throw installFailure(o)
                        }
                    }
                }
            }
        } catch (c: CancellationException) {
            if (!ended) withContext(NonCancellable) { runCatching { http.delete("${e.url}/v1/models/${model.encodeURLPathPart()}") { auth(e); short() } } }
            throw c
        }
        if (!ended) throw CavsMeshException("MESH-E-SERVE", "the download of $model stopped before it ended")
        send(EnsureEvent.Ready(model, version.orEmpty(), bytes, offline = false, engine = kind, device = "", loadMs = 0))
    }

    /** Removes [model] for every app (MODELS.md §3). Returns its size, as the runtime knew it. */
    override suspend fun remove(model: String): Long = call { e ->
        val size = runCatching { installedOn(e) }.getOrNull()?.firstOrNull { it.model == model }?.bytesOnDisk ?: 0L
        http.delete("${e.url}/v1/models/${model.encodeURLPathPart()}") { auth(e); short() }.ok()
        size
    }

    /** Serve unloads what nobody uses by itself; an app does not unload for the others. */
    override suspend fun unload(model: String) {}

    override suspend fun resetSession(session: String) {}

    // ---- chat

    override suspend fun chat(model: String, request: ChatRequest): ChatResponse =
        (chatStream(model, request).last() as ChatEvent.Done).response

    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> = channelFlow {
        val body = ServeRequests.chat(model, request).toString()
        call { e ->
            val start = TimeSource.Monotonic.markNow()
            val acc = ChatAccumulator()
            http.preparePost("${e.url}/v1/chat/completions") {
                auth(e); long()
                contentType(ContentType.Application.Json)
                setBody(body)
            }.execute { r ->
                r.ok()
                readSse(r.bodyAsChannel()) { ev ->
                    if (ev.data == "[DONE]") return@readSse
                    val o = parse(ev.data)
                    (o["error"] as? JsonObject)?.let { err ->
                        throw ServeErrors.from(500, JsonObject(mapOf("error" to err)).toString())
                    }
                    acc.add(o, start.elapsedNow().inWholeMilliseconds)?.let { send(ChatEvent.Delta(it)) }
                }
            }
            send(ChatEvent.Done(acc.response(start.elapsedNow().inWholeMilliseconds, kind)))
        }
    }

    // ---- speech

    override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean): Transcript = call { e ->
        val r = http.submitFormWithBinaryData(
            url = "${e.url}/v1/audio/transcriptions",
            formData = formData {
                append("model", model)
                append("response_format", if (timestamps) "verbose_json" else "json")
                language?.takeIf { it.isNotBlank() }?.let { append("language", it.substringBefore('-')) }
                append("file", wav, Headers.build {
                    append(HttpHeaders.ContentType, "audio/wav")
                    append(HttpHeaders.ContentDisposition, "filename=\"audio.wav\"")
                })
            },
        ) { auth(e); long() }.ok()
        val text = r.bodyAsText()
        val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return@call Transcript(text.trim(), emptyList())
        val segments = (o["segments"] as? JsonArray).orEmpty().mapNotNull { s ->
            val so = s as? JsonObject ?: return@mapNotNull null
            Segment(((so.double("start") ?: 0.0) * 1000).toLong(), ((so.double("end") ?: 0.0) * 1000).toLong(), so.str("text").orEmpty().trim())
        }
        Transcript(o.str("text").orEmpty().trim(), segments)
    }

    override suspend fun speak(model: String, text: String, voice: String?, speed: Float): Speech = call { e ->
        val r = http.post("${e.url}/v1/audio/speech") {
            auth(e); long()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("model", model)
                put("input", text)
                voice?.takeIf { it.isNotBlank() }?.let { put("voice", it) }
                put("speed", speed)
                put("response_format", "wav")
            }.toString())
        }.ok()
        val wav = r.readRawBytes()
        Speech(wav, Wav.info(wav)?.sampleRate ?: 24_000, listOfNotNull(voice))
    }

    // ---- status

    override suspend fun deviceInfo(): DeviceInfo = call { e ->
        val s = json(e, "/v1/status")
        val device = s.str("device")
        DeviceInfo(
            version = s.str("version") ?: e.version.orEmpty(),
            engines = listOf("cavs-mesh serve"),
            cpu = CpuInfo(System.getProperty("os.arch").orEmpty(), Runtime.getRuntime().availableProcessors(), emptyList()),
            gpus = listOfNotNull(device?.takeIf { it != "cpu" }?.let { GpuInfo(it, it, 0) }),
            memory = MemoryInfo(totalRamBytes, 0),
            rawJson = s.toString(),
        )
    }

    // ---- events

    /**
     * Serve's `/v1/events`, opened again whenever it drops (serve stopped, was replaced, the
     * computer slept): each new connection starts with a snapshot. On a serve of API 0, which has
     * no events, what changed is asked every [pollEvery], and the API-level rule is applied again
     * every [upgradeEvery].
     */
    override fun events(): Flow<RuntimeEvent> = channelFlow {
        var backoff = reconnectDelay
        while (isActive) {
            val e = try {
                locator.endpoint()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                send(RuntimeEvent.Connection(false))
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
                continue
            }
            if (e.api >= 1) {
                try {
                    http.prepareGet("${e.url}/v1/events") { auth(e); long() }.execute { r ->
                        r.ok()
                        send(RuntimeEvent.Connection(true))
                        backoff = reconnectDelay
                        readSse(r.bodyAsChannel()) { ev -> event(ev)?.let { send(it) } }
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
                send(RuntimeEvent.Connection(false))
            } else {
                pollEvents(e)
            }
            // it may have stopped (its idle exit, a crash, an upgrade): find it, or start it, again
            if (!locator.healthy(e)) runCatching { locator.reconnect(e) }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
        }
    }

    internal fun event(ev: SseEvent): RuntimeEvent? {
        val o = parse(ev.data)
        return when (ev.event) {
            "installed" -> (o["models"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.let { listed ->
                remember(listed)
                RuntimeEvent.Installed(listed.mapNotNull(::installedOf))
            }
            "pull" -> RuntimeEvent.Pull(o.str("model") ?: return null, phase(o.str("phase")), o.long("bytes_done") ?: 0L, o.long("bytes_total") ?: 0L)
            "pull_done" -> RuntimeEvent.PullDone(o.str("model") ?: return null, o.str("version"))
            "pull_error" -> installFailure(o).let { f ->
                RuntimeEvent.PullError(o.str("model") ?: return null, f.code, f.message.orEmpty(), f.bytesNeeded, f.bytesFree, f.reason)
            }
            "status" -> status(o)
            "catalog" -> RuntimeEvent.CatalogChanged
            else -> null
        }
    }

    private fun status(o: JsonObject): RuntimeEvent.Status {
        val resident = when (val r = o["resident"]) {
            is JsonArray -> r.mapNotNull { x -> (x as? JsonObject)?.let { it.str("model") ?: it.str("id") } ?: (x as? JsonPrimitive)?.contentOrNull }
            else -> listOfNotNull(o.str("loaded_model"))
        }
        residents = resident.toSet()
        return RuntimeEvent.Status(resident, o.str("loading"))
    }

    /** API 0: what changed, asked every [pollEvery], until it is time to try the rule again. */
    private suspend fun ProducerScope<RuntimeEvent>.pollEvents(e: ServeEndpoint) {
        var lastInstalled: List<InstalledModel>? = null
        var lastStatus: RuntimeEvent.Status? = null
        var pulling = mapOf<String, RuntimeEvent.Pull>()
        val since = TimeSource.Monotonic.markNow()
        var told = false
        while (isActive && since.elapsedNow() < upgradeEvery) {
            val ok = try {
                val s = json(e, "/v1/status")
                val st = status(s)
                val list = installedOn(e)
                if (!told) { send(RuntimeEvent.Connection(true)); told = true }
                if (list != lastInstalled) { send(RuntimeEvent.Installed(list)); lastInstalled = list }
                if (st != lastStatus) { send(st); lastStatus = st }
                val now = (s["pulls"] as? JsonArray).orEmpty().mapNotNull { p ->
                    val po = p as? JsonObject ?: return@mapNotNull null
                    val id = po.str("model") ?: return@mapNotNull null
                    id to RuntimeEvent.Pull(id, phase(po.str("phase")), po.long("bytes_done") ?: 0L, po.long("bytes_total") ?: 0L)
                }.toMap()
                now.values.filter { it != pulling[it.model] }.forEach { send(it) }
                (pulling.keys - now.keys).forEach { id ->
                    if (list.any { it.model == id }) send(RuntimeEvent.PullDone(id, list.first { it.model == id }.manifestId))
                    else send(RuntimeEvent.PullError(id, "cancelled", "the download stopped"))
                }
                pulling = now
                true
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                false
            }
            if (!ok) {
                if (told) send(RuntimeEvent.Connection(false))
                return
            }
            delay(pollEvery)
        }
        runCatching { locator.upgrade() }
    }

    override fun close() {}

    companion object {
        private val MAX_BACKOFF = 10.seconds

        /** Serve's download phases, before and with model sources, in the app's words ([InstallPhase]). */
        fun phase(serve: String?): String = InstallPhase.normalize(serve)

        /** A pull's `error` (or `pull_error`) with what SOURCES.md §10 errors add, when serve adds it. */
        internal fun installFailure(o: JsonObject) = InstallFailure(
            code = o.str("code") ?: "internal_error",
            message = o.str("message") ?: "the download failed",
            bytesNeeded = o.long("bytes_needed"),
            bytesFree = o.long("bytes_free"),
            reason = o.str("reason"),
        )

        /** Whether [t] says serve did not answer at all (rather than answering with an error). */
        fun isUnreachable(t: Throwable): Boolean {
            var c: Throwable? = t
            while (c != null) {
                if (c is java.net.ConnectException || c is java.net.NoRouteToHostException ||
                    c is io.ktor.client.network.sockets.ConnectTimeoutException
                ) return true
                c = c.cause
            }
            return false
        }

        internal fun parse(text: String): JsonObject =
            runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
internal fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

/** Serve's errors (OpenAI's shape) as the SDK's exception, with the codes the app reacts to. */
object ServeErrors {
    fun from(status: Int, body: String): CavsMeshException {
        val err = (ServeMeshClient.parse(body)["error"] as? JsonObject)
        val code = err?.str("code")
        val message = err?.str("message") ?: body.take(300).ifBlank { "HTTP $status" }
        val mapped = when {
            // audio or images for a model that does not take them (MODELS.md §3)
            status == 400 && code == "invalid_request" && err.str("param") == "messages" -> "MESH-E-UNSUPPORTED"
            code != null -> code
            status >= 500 -> "MESH-E-SERVE"
            else -> "http_$status"
        }
        return CavsMeshException(mapped, message)
    }
}

/** The OpenAI requests serve takes, from the SDK's types. */
object ServeRequests {
    fun chat(model: String, r: ChatRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        putJsonArray("messages") { r.messages.forEach { add(message(it)) } }
        if (r.tools.isNotEmpty()) {
            putJsonArray("tools") {
                r.tools.forEach { t ->
                    addJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", t.name)
                            put("description", t.description)
                            put("parameters", runCatching { Json.parseToJsonElement(t.parametersJson) }.getOrElse { JsonObject(emptyMap()) })
                            // runtimes before `structured-output` ignore it
                            if (t.strict) put("strict", true)
                        }
                    }
                }
            }
        }
        r.temperature?.let { put("temperature", it) }
        r.topP?.let { put("top_p", it) }
        r.topK?.let { put("top_k", it) }
        r.minP?.let { put("min_p", it) }
        // left out, serve applies the catalog entry's (0.9.15 on)
        r.repetitionPenalty?.let { put("repetition_penalty", it) }
        r.presencePenalty?.let { put("presence_penalty", it) }
        r.frequencyPenalty?.let { put("frequency_penalty", it) }
        r.repeatLastN?.let { put("repeat_last_n", it) }
        // left out, serve ends the thoughts in time for an answer (0.9.16 on)
        r.reasoningBudget?.let { put("reasoning_budget", it) }
        r.maxTokens?.let { put("max_tokens", it) }
        r.seed?.let { put("seed", it) }
        if (r.stop.isNotEmpty()) putJsonArray("stop") { r.stop.forEach { add(it) } }
        if (r.reasoning) putJsonObject("chat_template_kwargs") { put("enable_thinking", true) }
    }

    private fun message(m: com.bitlakelab.cavs.mesh.ChatMessage): JsonObject = buildJsonObject {
        put("role", m.role.name.lowercase())
        val onlyText = m.parts.all { it is Part.Text }
        if (onlyText) {
            put("content", m.parts.joinToString("") { (it as Part.Text).text })
        } else {
            putJsonArray("content") {
                m.parts.forEach { p ->
                    when (p) {
                        is Part.Text -> addJsonObject { put("type", "text"); put("text", p.text) }
                        is Part.Image -> addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", "data:${p.mime};base64," + Base64.encode(p.bytes)) }
                        }
                        is Part.Audio -> addJsonObject {
                            put("type", "input_audio")
                            putJsonObject("input_audio") { put("data", Base64.encode(p.wav)); put("format", "wav") }
                        }
                    }
                }
            }
        }
        if (m.toolCalls.isNotEmpty()) {
            putJsonArray("tool_calls") {
                m.toolCalls.forEach { c ->
                    addJsonObject {
                        put("id", c.id)
                        put("type", "function")
                        putJsonObject("function") { put("name", c.name); put("arguments", c.argumentsJson) }
                    }
                }
            }
        }
        m.toolCallId?.let { put("tool_call_id", it) }
    }
}

/** Puts a streamed answer back together: text, thoughts, calls, usage and timings. */
internal class ChatAccumulator {
    private val text = StringBuilder()
    private val reasoning = StringBuilder()
    private val calls = sortedMapOf<Int, Triple<String, String, StringBuilder>>()
    private var finish = "stop"
    private var promptTokens = 0
    private var completionTokens = 0
    private var cached = 0
    private var firstMs: Long? = null
    private var lastMs: Long? = null
    private var chunks = 0
    private val raw = StringBuilder()

    /**
     * Adds a chunk; returns the text it adds, if any. A chunk with `finish_reason` may also carry
     * the whole answer as `message` when it differs from what was streamed (serve 0.9.15 on: a
     * model that closes its thoughts twice, whose answer is only what follows the last close), and
     * that message is then the answer and the thoughts.
     */
    fun add(o: JsonObject, atMs: Long): String? {
        if (raw.isEmpty()) raw.append(o.toString())
        (o["usage"] as? JsonObject)?.let { u ->
            promptTokens = u.int("prompt_tokens") ?: promptTokens
            completionTokens = u.int("completion_tokens") ?: completionTokens
            cached = (u["prompt_tokens_details"] as? JsonObject)?.int("cached_tokens") ?: cached
        }
        val choice = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        choice.str("finish_reason")?.let { finish = it }
        val corrected = choice["message"] as? JsonObject
        val delta = choice["delta"] as? JsonObject
        if (delta == null) {
            corrected?.let(::correct)
            return null
        }
        var added: String? = null
        delta.str("reasoning_content")?.takeIf { it.isNotEmpty() }?.let {
            reasoning.append(it)
            if (firstMs == null) firstMs = atMs
            lastMs = atMs
        }
        delta.str("content")?.takeIf { it.isNotEmpty() }?.let {
            text.append(it)
            if (firstMs == null) firstMs = atMs
            lastMs = atMs
            chunks++
            added = it
        }
        (delta["tool_calls"] as? JsonArray).orEmpty().forEach { tc ->
            val t = tc as? JsonObject ?: return@forEach
            val index = t.int("index") ?: 0
            val fn = t["function"] as? JsonObject
            val (id, name, args) = calls.getOrPut(index) { Triple(t.str("id").orEmpty(), fn?.str("name").orEmpty(), StringBuilder()) }
            val newId = t.str("id")?.takeIf { it.isNotEmpty() } ?: id
            val newName = fn?.str("name")?.takeIf { it.isNotEmpty() } ?: name
            fn?.str("arguments")?.let { args.append(it) }
            calls[index] = Triple(newId, newName, args)
            if (firstMs == null) firstMs = atMs
            lastMs = atMs
        }
        corrected?.let(::correct)
        return added
    }

    private fun correct(message: JsonObject) {
        text.setLength(0)
        text.append(message.str("content").orEmpty())
        reasoning.setLength(0)
        reasoning.append(message.str("reasoning_content").orEmpty())
    }

    /**
     * Serve gives no timings: the decode speed is the tokens after the first over the time between
     * the first and the last one to arrive. An answer too short to time, or one that arrived at
     * once (held back, then sent), has none (0) rather than a wrong one.
     */
    fun response(totalMs: Long, engine: String): ChatResponse {
        val ttft = firstMs ?: totalMs
        val completion = completionTokens.takeIf { it > 0 } ?: chunks
        val spanMs = (lastMs ?: ttft) - ttft
        val decodeMs = spanMs.coerceAtLeast(1)
        val decodeTps = if (completion >= 2 && spanMs >= MIN_DECODE_MS) (completion - 1) * 1000.0 / spanMs else 0.0
        return ChatResponse(
            text = text.toString(),
            reasoning = reasoning.toString().ifEmpty { null },
            toolCalls = calls.values.mapIndexed { i, (id, name, args) ->
                com.bitlakelab.cavs.mesh.ToolCall(id.ifEmpty { "call_$i" }, name, args.toString().ifEmpty { "{}" })
            },
            finishReason = finish,
            promptTokens = promptTokens,
            completionTokens = completion,
            timings = Timings(
                loadMs = 0, prefillMs = ttft, ttftMs = ttft, decodeMs = decodeMs,
                prefillTps = if (ttft > 0) promptTokens * 1000.0 / ttft else 0.0,
                decodeTps = decodeTps,
                reusedTokens = cached,
            ),
            engine = engine, device = "", rawJson = raw.toString(),
        )
    }

    private companion object {
        /** Below this, millisecond clocks and chunks read together make any speed a guess. */
        const val MIN_DECODE_MS = 10L
    }
}
