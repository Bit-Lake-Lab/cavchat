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
 * Finds the shared serve or starts it (MODELS.md §3), with the rule both apps follow each time
 * they attach to a live serve (at start and on every reconnect):
 *
 * - a live serve with [requiredApi] or more is used: never downgraded;
 * - one with less is replaced by this app's binary when that one serves a higher level and the
 *   live one is idle (no pull, nothing loading, no stream open but `/v1/events`);
 * - so is one at this app's level that lacks a feature this app's binary has (`sources`: models
 *   from their publishers), when idle: an older build of the same level would otherwise keep
 *   running for as long as an app holds its events open;
 * - so is one at this app's level with every feature but an older `version` (semver from
 *   `/v1/status`; one that does not parse is never replaced), when idle: the engine fixes this
 *   app ships reach the user without waiting for an idle exit. The same or a newer version is
 *   used, so the rule only moves forward and two apps never take turns replacing it;
 * - a busy serve is used for what it supports, and [upgrade] tries again later when it is below
 *   [requiredApi].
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
            val own = binary() ?: return found
            val why = replacement(api, status, own) ?: return found
            if (status == null || !isIdle(status)) {
                val until = if (api < requiredApi) "until it is idle" else "as it is"
                log("the model runtime (${found.version}, API $api) is busy; using it $until")
                return found
            }
            log("replacing the model runtime ${found.version} (API $api) with ${own.version} (API ${own.api}$why)")
            stop(found)
        }
        return start()
    }

    /**
     * Why this app's binary [own] replaces the live serve at level [api] (reported by [status]) once
     * it is idle, as the end of the log line; null: the live one is used.
     */
    private fun replacement(api: Int, status: JsonObject?, own: MeshBinary): String? {
        if (api < requiredApi && own.api > api) return ""
        // a higher level is never replaced, for a feature or a version
        if (status == null || own.api < api) return null
        val lacking = own.features - featuresOf(status)
        if (lacking.isNotEmpty()) return ", which adds ${lacking.sorted().joinToString()}"
        val live = (status["version"] as? JsonPrimitive)?.contentOrNull
        if (own.api == api && (compareVersions(live, own.version) ?: 0) < 0) return ", a newer build"
        return null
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

        private val SEMVER = Regex(
            "(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)" +
                "(?:-((?:0|[1-9]\\d*|\\d*[A-Za-z-][0-9A-Za-z-]*)(?:\\.(?:0|[1-9]\\d*|\\d*[A-Za-z-][0-9A-Za-z-]*))*))?" +
                "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?",
        )

        /** Two numbers without leading zeros, of any length. */
        private fun compareNumbers(a: String, b: String): Int =
            if (a.length != b.length) a.length.compareTo(b.length) else a.compareTo(b)

        /**
         * Semantic-versioning precedence of [a] against [b] (negative: [a] is older); null when
         * either is missing or does not parse (`dev`, `unknown`, `0.8`).
         */
        fun compareVersions(a: String?, b: String?): Int? {
            val x = a?.let { SEMVER.matchEntire(it.trim()) } ?: return null
            val y = b?.let { SEMVER.matchEntire(it.trim()) } ?: return null
            for (i in 1..3) compareNumbers(x.groupValues[i], y.groupValues[i]).let { if (it != 0) return it }
            val p = x.groupValues[4]
            val q = y.groupValues[4]
            // a release follows its pre-releases
            if (p.isEmpty() || q.isEmpty()) return (if (p.isEmpty()) 1 else 0) - (if (q.isEmpty()) 1 else 0)
            val ps = p.split('.')
            val qs = q.split('.')
            for (i in 0 until minOf(ps.size, qs.size)) {
                val m = ps[i].all(Char::isDigit)
                val n = qs[i].all(Char::isDigit)
                val c = when {
                    m && n -> compareNumbers(ps[i], qs[i])
                    m -> -1 // numeric identifiers come before alphanumeric ones
                    n -> 1
                    else -> ps[i].compareTo(qs[i])
                }
                if (c != 0) return c
            }
            return ps.size.compareTo(qs.size)
        }

        fun randomToken(): String {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
