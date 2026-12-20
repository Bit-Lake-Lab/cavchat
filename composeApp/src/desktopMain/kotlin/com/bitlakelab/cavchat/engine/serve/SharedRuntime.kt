package com.bitlakelab.cavchat.engine.serve

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File

/**
 * The model runtime this computer's apps share (cavchat-cloud docs/MODELS.md §1–§3): one folder per
 * user, opened only by `cavs-mesh serve`, which CavChat and CavCode start with the same flags.
 */
object SharedRuntime {
    /** The hub both apps use unless the folder's `config.json` names another. */
    const val DEFAULT_SOURCE = com.bitlakelab.cavchat.engine.Hub.SOURCE

    /** The key every model must be signed with: built into both apps, not configurable. */
    const val SIGNING_KEY = "d95b26a0d020f7c6bd71959bbaa08a28b90fbb3fabb1e9a18c8e1e48e4edb57c"

    /** The unified catalog's file in the hub. */
    const val CATALOG_KEY = com.bitlakelab.cavchat.engine.Hub.CATALOG_KEY

    /** The API level this app needs: `/v1/events`, audio in chat, transcription and speech. */
    const val REQUIRED_API = 1

    /** Seconds without a request, a stream or a download before serve stops by itself. */
    const val IDLE_EXIT_S = 900

    const val STATE_FILE = "serve.json"
    const val LOG_FILE = "serve.log"
    const val CONFIG_FILE = "config.json"

    /**
     * The folder: `CAVCHAT_RUNTIME_DIR`; else `$XDG_DATA_HOME/cavchat/runtime` or
     * `~/.local/share/cavchat/runtime` (macOS and Linux), `%USERPROFILE%\.local\share\cavchat\runtime`
     * (Windows).
     */
    fun folder(
        env: (String) -> String? = System::getenv,
        osName: String = System.getProperty("os.name").orEmpty(),
        home: String = System.getProperty("user.home").orEmpty(),
    ): File {
        env("CAVCHAT_RUNTIME_DIR")?.takeIf { it.isNotBlank() }?.let { return File(it) }
        if (osName.startsWith("Windows")) {
            val profile = env("USERPROFILE")?.takeIf { it.isNotBlank() } ?: home
            return File(profile, ".local\\share\\cavchat\\runtime".replace('\\', File.separatorChar))
        }
        val data = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File) ?: File(home, ".local/share")
        return File(data, "cavchat/runtime")
    }

    /** The hub to pass to serve: `config.json`'s `source`, else [DEFAULT_SOURCE]. */
    fun source(folder: File): String = config(folder, "source") ?: DEFAULT_SOURCE

    /**
     * The catalog to pass to a serve with model sources (SOURCES.md §9): `config.json`'s
     * `catalog`; null without one, and serve reads our backend's.
     */
    fun catalog(folder: File): String? = config(folder, "catalog")

    private fun config(folder: File, key: String): String? {
        val config = File(folder, CONFIG_FILE).takeIf { it.isFile } ?: return null
        val json = runCatching { Json.parseToJsonElement(config.readText()) as? JsonObject }.getOrNull()
        return (json?.get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * The flags both apps start serve with (MODELS.md §3), so whichever starts it, it is the same
     * server; [catalog] (`--catalog`) only for a serve with model sources.
     */
    fun serveArgs(folder: File, source: String, token: String, catalog: String? = null): List<String> = listOf(
        "serve",
        "--source", source,
        "--data-dir", folder.path,
        "--state-file", File(folder, STATE_FILE).path,
        "--listen", "127.0.0.1:0",
        "--api-token", token,
        "--require", "signed-by $SIGNING_KEY",
        "--catalog-key", CATALOG_KEY,
        "--idle-exit", IDLE_EXIT_S.toString(),
    ) + (catalog?.let { listOf("--catalog", it) } ?: emptyList())
}

/** Where a running serve answers: its state file, `{"pid","url","token","version","api"}`. */
data class ServeEndpoint(
    val url: String,
    val token: String,
    val version: String? = null,
    /** The API level: absent before level 1, which counts as 0. */
    val api: Int = 0,
    val pid: Long? = null,
) {
    companion object {
        fun parse(text: String): ServeEndpoint? = runCatching {
            val o = Json.parseToJsonElement(text) as? JsonObject ?: return null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            val url = s("url")?.trimEnd('/') ?: return null
            val token = s("token") ?: return null
            ServeEndpoint(url, token, s("version"), (o["api"] as? JsonPrimitive)?.intOrNull ?: 0, (o["pid"] as? JsonPrimitive)?.longOrNull)
        }.getOrNull()
    }
}
