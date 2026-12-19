package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.settings.EngineMode

/**
 * What the app is started with, besides a plain launch: a screen to open, a prompt to send, the
 * engine and source to use. Scripts (screenshots, the benchmark) and deep links use it.
 *
 * Arguments are `--cavchat-<key>=<value>` (desktop and iOS launch arguments); Android passes the same
 * keys as intent extras (`cavchat-route`, `cavchat-prompt`, ...).
 */
data class LaunchOptions(
    val route: Route? = null,
    /** Sent once to the chat-shaped screen [route] opens, when its model is ready. */
    val prompt: String? = null,
    val engine: EngineMode? = null,
    val source: String? = null,
    /** Bearer token for the source (`token`, or `token-file`: a file on this machine holding it). */
    val token: String? = null,
    /** A catalog URL or a file path on this machine; loaded at start. */
    val catalog: String? = null,
    /** Every `--cavchat-*` pair as given, for features that read their own keys (the benchmark). */
    val values: Map<String, String> = emptyMap(),
) {
    companion object {
        const val PREFIX = "--cavchat-"

        fun parse(args: List<String>): LaunchOptions {
            val values = args.filter { it.startsWith(PREFIX) && '=' in it }
                .associate { it.removePrefix(PREFIX).substringBefore('=') to it.substringAfter('=') }
            return fromValues(values)
        }

        fun fromValues(values: Map<String, String>) = LaunchOptions(
            route = values["route"]?.let(Routes::parse),
            prompt = values["prompt"]?.takeIf { it.isNotBlank() },
            engine = when (values["engine"]?.lowercase()) {
                "demo" -> EngineMode.Demo
                "mesh", "auto" -> EngineMode.Auto
                else -> null
            },
            source = values["source"]?.takeIf { it.isNotBlank() },
            catalog = values["catalog"]?.takeIf { it.isNotBlank() },
            token = values["token"]?.takeIf { it.isNotBlank() }
                ?: values["token-file"]?.let { com.bitlakelab.cavchat.platform.Files.readText(it)?.trim() },
            values = values,
        )
    }
}

/** Holds the launch options until each part is used once. */
class LaunchRequests(options: LaunchOptions = LaunchOptions()) {
    var options: LaunchOptions = options
        private set
    private var promptTaken = false
    private var benchmarkTaken = false
    private var dictationTaken = false

    fun set(o: LaunchOptions) {
        options = o
        promptTaken = false
        benchmarkTaken = false
        dictationTaken = false
    }

    /**
     * `--cavchat-dictate=<wav>`: a file on this machine fed to the first dictation button instead of
     * the microphone (scripts, and devices without one); once.
     */
    fun takeDictation(): String? {
        if (dictationTaken) return null
        val path = options.values["dictate"]?.takeIf { it.isNotBlank() } ?: return null
        dictationTaken = true
        return path
    }

    /**
     * `--cavchat-bench-run=1` with a `benchmark[:<model>]` route: the benchmark to start without a tap
     * (the `bench-*` keys, docs/BENCHMARK.md); once.
     */
    fun takeBenchmark(): com.bitlakelab.cavchat.feature.benchmark.BenchmarkSettings? {
        val r = options.route as? Route.Benchmark ?: return null
        if (benchmarkTaken || !flag("bench-run")) return null
        benchmarkTaken = true
        return com.bitlakelab.cavchat.feature.benchmark.BenchmarkSettings.fromLaunch(options.values, r.modelId)
    }

    private val _catalogReady = kotlinx.coroutines.flow.MutableStateFlow(true)
    /**
     * False while the catalog named by `--cavchat-catalog` loads: a launch download waits for it, or it
     * would fetch the model the bundled catalog names.
     */
    val catalogReady: kotlinx.coroutines.flow.StateFlow<Boolean> = _catalogReady

    fun catalogLoading(loading: Boolean) {
        _catalogReady.value = !loading
    }

    /** `--cavchat-download=1`: download the model the launch opened. */
    val autoDownload: Boolean get() = flag("download")

    /**
     * `--cavchat-accept-license=1`: whoever runs the script accepts the licence of the model it opens
     * (Gemma's terms); without it a model that asks for acceptance is not downloaded.
     */
    val acceptLicense: Boolean get() = flag("accept-license")

    /**
     * `--cavchat-attach=<path>[,<path>]`: files on this machine (desktop, the iOS simulator) attached to
     * the launch prompt: images, or audio (WAV, or what the platform decodes).
     */
    fun attachments(): List<com.bitlakelab.cavchat.ui.chat.PendingAttachment> =
        options.values["attach"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { path ->
            val bytes = com.bitlakelab.cavchat.platform.Files.readBytes(path) ?: return@mapNotNull null
            val name = path.substringAfterLast('/')
            val ext = name.substringAfterLast('.').lowercase()
            val image = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp")[ext]
            if (image != null) {
                com.bitlakelab.cavchat.ui.chat.PendingAttachment(com.bitlakelab.cavchat.ui.chat.PendingAttachment.Kind.Image, name, image, bytes)
            } else {
                val wav = com.bitlakelab.cavchat.media.AudioFiles.toWav(bytes, "audio/$ext") ?: return@mapNotNull null
                com.bitlakelab.cavchat.ui.chat.PendingAttachment(com.bitlakelab.cavchat.ui.chat.PendingAttachment.Kind.Audio, name, "audio/wav", wav)
            }
        }

    private fun flag(key: String) = options.values[key]?.lowercase() in setOf("1", "true", "yes")

    /** The prompt, for the screen of [taskId] when the launch opened it; once. */
    fun takePrompt(taskId: String): String? {
        val r = options.route as? Route.Task ?: return null
        if (promptTaken || r.taskId != taskId) return null
        promptTaken = true
        return options.prompt
    }
}

object Routes {
    /**
     * `home`, `explore`, `settings`, `models[:task]`, `info:<model>`, `task:<task>[:<model>]`,
     * `benchmark[:<model>]`, `cavcode[:<host>[:<session>]]`.
     */
    fun parse(name: String): Route? {
        val parts = name.trim().split(':', limit = 3)
        val arg = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return when (parts[0]) {
            "home" -> Route.Home
            "explore" -> Route.Explore
            "settings" -> Route.Settings
            "models" -> Route.Models(arg)
            "info" -> arg?.let { Route.ModelInfo(it) }
            "task" -> arg?.let { Route.Task(it, parts.getOrNull(2)?.takeIf { m -> m.isNotBlank() }) }
            "benchmark" -> Route.Benchmark(name.substringAfter(':', "").ifBlank { null })
            "cavcode" -> when {
                arg == null -> Route.CavCode
                else -> parts.getOrNull(2)?.takeIf { it.isNotBlank() }?.let { Route.CavCodeSession(arg, it) } ?: Route.CavCodeHost(arg)
            }
            else -> null
        }
    }

    fun backStack(route: Route?): List<Route> = when (route) {
        null, Route.Home -> listOf(Route.Home)
        is Route.CavCodeHost -> listOf(Route.Home, Route.CavCode, route)
        is Route.CavCodeSession -> listOf(Route.Home, Route.CavCode, Route.CavCodeHost(route.hostId), route)
        else -> listOf(Route.Home, route)
    }
}
