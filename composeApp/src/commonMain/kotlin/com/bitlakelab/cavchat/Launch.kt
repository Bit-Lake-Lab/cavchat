package com.bitlakelab.cavchat

/**
 * What the app is started with, besides a plain launch: a screen to open, a prompt to send, the
 * source to use. Scripts (screenshots, end-to-end runs) and deep links use it.
 *
 * Arguments are `--cavchat-<key>=<value>` (desktop and iOS launch arguments); Android passes the same
 * keys as intent extras (`cavchat-route`, `cavchat-prompt`, ...).
 */
data class LaunchOptions(
    val route: Route? = null,
    /** The chat model to use (`model`, or the model of a `task:llm_chat:<model>` route). */
    val model: String? = null,
    /** Sent once to the chat, when its model is ready. */
    val prompt: String? = null,
    val source: String? = null,
    /** Bearer token for the source (`token`, or `token-file`: a file on this machine holding it). */
    val token: String? = null,
    /** A catalog URL or a file path on this machine; loaded at start. */
    val catalog: String? = null,
    /**
     * The model catalog the embedded runtime reads (`models-catalog`: a catalog v5 URL, a path on
     * this device, or `hub` for none); kept in the settings.
     */
    val modelsCatalog: String? = null,
    /** Every `--cavchat-*` pair as given, for features that read their own keys. */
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
            model = values["model"]?.takeIf { it.isNotBlank() } ?: values["route"]?.let(Routes::taskModel),
            prompt = values["prompt"]?.takeIf { it.isNotBlank() },
            source = values["source"]?.takeIf { it.isNotBlank() },
            catalog = values["catalog"]?.takeIf { it.isNotBlank() },
            modelsCatalog = values["models-catalog"]?.takeIf { it.isNotBlank() },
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
    private var dictationTaken = false

    fun set(o: LaunchOptions) {
        options = o
        promptTaken = false
        dictationTaken = false
    }

    /**
     * `--cavchat-dictate=<wav>`: a file on this machine fed to the first dictation button instead of
     * the microphone (scripts, and devices without one); once.
     */
    /** Whether a `--cavchat-dictate` file is still waiting for the dictation button. */
    val hasDictation: Boolean get() = !dictationTaken && !options.values["dictate"].isNullOrBlank()

    fun takeDictation(): String? {
        if (dictationTaken) return null
        val path = options.values["dictate"]?.takeIf { it.isNotBlank() } ?: return null
        dictationTaken = true
        return path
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
     * `--cavchat-update=1`: update the model the launch opened when its catalog has a newer version
     * (what the picker's Update does), then send the prompt to that version.
     */
    val autoUpdate: Boolean get() = flag("update")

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

    /** The prompt, for the chat; once. */
    fun takePrompt(): String? {
        if (promptTaken || options.prompt == null) return null
        promptTaken = true
        return options.prompt
    }
}

object Routes {
    /**
     * `home`, `settings`, `skills`, `cavcode[:<host>[:<session>]]`, `tools[:converter|:esp32]`.
     * `task:llm_chat[:<model>]` (the former feature routes, still used by scripts) opens the chat.
     */
    fun parse(name: String): Route? {
        val parts = name.trim().split(':', limit = 3)
        val arg = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return when (parts[0]) {
            "home", "task" -> Route.Home
            "settings" -> Route.Settings
            "skills" -> Route.Skills
            "cavcode" -> when {
                arg == null -> Route.CavCode
                else -> parts.getOrNull(2)?.takeIf { it.isNotBlank() }?.let { Route.CavCodeSession(arg, it) } ?: Route.CavCodeHost(arg)
            }
            "tools" -> when (arg) {
                null -> Route.Tools
                "converter" -> Route.Converter
                "esp32" -> Route.Esp32
                else -> null
            }
            else -> null
        }
    }

    /** The model a `task:<task>:<model>` route names. */
    fun taskModel(name: String): String? {
        val parts = name.trim().split(':', limit = 3)
        return if (parts[0] == "task") parts.getOrNull(2)?.takeIf { it.isNotBlank() } else null
    }

    fun backStack(route: Route?): List<Route> = when (route) {
        null, Route.Home -> listOf(Route.Home)
        Route.Skills -> listOf(Route.Home, Route.Settings, route)
        is Route.CavCodeHost -> listOf(Route.Home, Route.CavCode, route)
        is Route.CavCodeSession -> listOf(Route.Home, Route.CavCode, Route.CavCodeHost(route.hostId), route)
        Route.Converter, Route.Esp32 -> listOf(Route.Home, Route.Tools, route)
        else -> listOf(Route.Home, route)
    }
}
