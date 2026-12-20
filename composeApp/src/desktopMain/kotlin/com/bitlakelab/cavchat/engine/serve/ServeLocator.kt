package com.bitlakelab.cavchat.engine.serve

import com.bitlakelab.cavs.mesh.CavsMeshException
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The `cavs-mesh` binary this app carries, the API level it serves and its features
 * (`sources`: catalog v5 and installs from the publishers, SOURCES.md §6).
 */
data class MeshBinary(val file: File, val version: String, val api: Int, val features: Set<String> = emptySet())

/** Starts and stops serve processes (a stand-in in the tests). */
interface ServeLauncher {
    /** Starts [binary] with [args], its output appended to [log]. */
    fun launch(binary: File, args: List<String>, log: File): LaunchedServe

    /** Asks the process [pid] to stop. */
    fun stop(pid: Long)
}

/** A serve this app started: [exitCode] is null while it runs. */
interface LaunchedServe {
    val exitCode: Int?
}

/** Real processes: serve outlives the app, which leaves it running for the next app. */
class ProcessLauncher : ServeLauncher {
    override fun launch(binary: File, args: List<String>, log: File): LaunchedServe {
        if (!binary.canExecute()) binary.setExecutable(true)
        log.parentFile?.mkdirs()
        val nul = File(if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "NUL" else "/dev/null")
        val process = ProcessBuilder(listOf(binary.path) + args)
            .redirectInput(ProcessBuilder.Redirect.from(nul))
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            .redirectErrorStream(true)
            .start()
        return object : LaunchedServe {
            override val exitCode: Int? get() = if (process.isAlive) null else process.exitValue()
        }
    }

    override fun stop(pid: Long) {
        ProcessHandle.of(pid).ifPresent { it.destroy() }
    }
}

/**
 * Finds the shared serve or starts it (MODELS.md §3), with the API-level rule both apps follow:
 *
 * - a live serve with [requiredApi] or more is used, whatever its version: never downgraded;
 * - one with less is replaced by this app's binary when that one serves a higher level and the
 *   live one is idle (no pull, nothing loading, no stream open but `/v1/events`);
 * - so is one at this app's level that lacks a feature this app's binary has (`sources`: models
 *   from their publishers), when idle: an older build of the same level would otherwise keep
 *   running for as long as an app holds its events open;
 * - otherwise it is used for what it supports, and [upgrade] tries again later.
 */
class ServeLocator(
    val folder: File,
    private val binary: () -> MeshBinary?,
    private val http: HttpClient,
    private val launcher: ServeLauncher = ProcessLauncher(),
    private val requiredApi: Int = SharedRuntime.REQUIRED_API,
    private val startTimeout: Duration = 60.seconds,
    private val stopTimeout: Duration = 10.seconds,
    private val poll: Duration = 100.milliseconds,
    private val log: (String) -> Unit = { System.err.println("CavChat: $it") },
    private val newToken: () -> String = ::randomToken,
) {
    private val lock = Mutex()

    @Volatile
    private var current: ServeEndpoint? = null

    private val stateFile get() = File(folder, SharedRuntime.STATE_FILE)

    /** The serve in use, found or started on first use. */
    suspend fun endpoint(): ServeEndpoint = current ?: lock.withLock { current ?: connect().also { current = it } }

    /** The serve in use, if one was found; never starts one. */
    fun known(): ServeEndpoint? = current

    /** Finds serve again (the one in use stopped answering), starting it when none is running. */
    suspend fun reconnect(failed: ServeEndpoint?): ServeEndpoint = lock.withLock {
        val c = current
        if (c != null && c != failed) return@withLock c
        current = null
        connect().also { current = it }
    }

    /** Below the required level: applies the rule again (the serve may be idle now). */
    suspend fun upgrade(): ServeEndpoint = lock.withLock {
        val c = current
        if (c != null && c.api >= requiredApi) return@withLock c
        current = null
        connect().also { current = it }
    }

    /** Whether the serve in use is below the level this app needs. */
    val degraded: Boolean get() = (current?.api ?: requiredApi) < requiredApi

    private suspend fun connect(): ServeEndpoint {
        val live = readState()?.takeIf { healthy(it) }
        if (live != null) {
            val status = status(live)
            val api = maxOf(live.api, status?.int("api") ?: 0)
            val found = live.copy(api = api)
            val own = binary()
            val lacking = if (status != null && own != null && own.api >= api) own.features - featuresOf(status) else emptySet()
            if (api >= requiredApi && lacking.isEmpty()) return found
            if (own == null || (own.api <= api && lacking.isEmpty())) return found
            if (status == null || !isIdle(status)) {
                log("the model runtime (${found.version}, API $api) is busy; using it until it is idle")
                return found
            }
            val why = if (lacking.isEmpty()) "" else ", which adds ${lacking.sorted().joinToString()}"
            log("replacing the model runtime ${found.version} (API $api) with ${own.version} (API ${own.api}$why)")
            stop(found)
        }
        return start()
    }

    private suspend fun start(): ServeEndpoint {
        val own = binary() ?: throw CavsMeshException(
            "runtime_missing", "The model runtime is missing from this installation of CavChat. Reinstall the app.",
        )
        withContext(Dispatchers.IO) { folder.mkdirs() }
        val before = stateFile.lastModified()
        val source = SharedRuntime.source(folder)
        val logFile = File(folder, SharedRuntime.LOG_FILE)
        val catalog = if (com.bitlakelab.cavchat.engine.RuntimeInfo.SOURCES in own.features) SharedRuntime.catalog(folder) else null
        val process = withContext(Dispatchers.IO) {
            launcher.launch(own.file, SharedRuntime.serveArgs(folder, source, newToken(), catalog), logFile)
        }
        val started = TimeSource.Monotonic.markNow()
        while (started.elapsedNow() < startTimeout) {
            delay(poll)
            val exit = process.exitCode
            val state = readState()
            val fresh = stateFile.exists() && stateFile.lastModified() != before
            // a second serve finds the live one, prints its address and exits 0
            if (state != null && (fresh || exit == 0) && healthy(state)) {
                val api = maxOf(state.api, status(state)?.int("api") ?: 0)
                log("model runtime ${state.version} (API $api) at ${state.url}")
                return state.copy(api = api)
            }
            if (exit != null && exit != 0) {
                throw CavsMeshException("runtime_failed", "The model runtime did not start. See ${logFile.path}")
            }
        }
        throw CavsMeshException("runtime_timeout", "The model runtime did not start within ${startTimeout.inWholeSeconds} s. See ${logFile.path}")
    }

    private suspend fun stop(e: ServeEndpoint) {
        val pid = e.pid ?: return
        withContext(Dispatchers.IO) { launcher.stop(pid) }
        val since = TimeSource.Monotonic.markNow()
        while (since.elapsedNow() < stopTimeout && healthy(e, 500)) delay(poll)
    }

    private fun readState(): ServeEndpoint? =
        stateFile.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }?.let(ServeEndpoint::parse)

    suspend fun healthy(e: ServeEndpoint, timeoutMs: Long = 2_000): Boolean = try {
        val r = http.get("${e.url}/health") { timeout { requestTimeoutMillis = timeoutMs; connectTimeoutMillis = timeoutMs } }
        r.status.isSuccess()
    } catch (c: CancellationException) {
        if (c is kotlinx.coroutines.TimeoutCancellationException) false else throw c
    } catch (_: Throwable) {
        false
    }

    /** `/v1/status`, null when it does not answer. */
    suspend fun status(e: ServeEndpoint): JsonObject? = try {
        val r = http.get("${e.url}/v1/status") {
            bearerAuth(e.token)
            timeout { requestTimeoutMillis = 2_000; connectTimeoutMillis = 2_000 }
        }
        if (r.status.isSuccess()) Json.parseToJsonElement(r.bodyAsText()) as? JsonObject else null
    } catch (c: CancellationException) {
        if (c is kotlinx.coroutines.TimeoutCancellationException) null else throw c
    } catch (_: Throwable) {
        null
    }

    companion object {
        /**
         * Idle, as both apps tell it: no pull, no model loading and no stream open (chat, pull,
         * transcription, speech; `/v1/events` is not counted). A serve of API 0 has no `streams`.
         */
        fun isIdle(status: JsonObject): Boolean {
            val pulls = status["pulls"] as? JsonArray
            val loading = status["loading"]
            val loadingNone = loading == null || loading is JsonNull || (loading as? JsonPrimitive)?.content == "false"
            val streams = (status["streams"] as? JsonPrimitive)?.intOrNull ?: 0
            return pulls.isNullOrEmpty() && loadingNone && streams == 0
        }

        /** What `/v1/status` says serve can do (`features`; none before model sources). */
        fun featuresOf(status: JsonObject): Set<String> =
            (status["features"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()

        private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

        fun randomToken(): String {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
