package com.bitlakelab.cavchat.update

import com.bitlakelab.cavchat.account.AccountEndpoints
import com.bitlakelab.cavchat.engine.serve.ServeLocator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The installer of one desktop release, as the downloads manifest lists it. */
data class DesktopRelease(
    /** `macos`, `windows` or `linux`. */
    val platform: String,
    val version: String,
    /** Where the installer is downloaded from (the API redirects to the bucket). */
    val url: String,
    val fileName: String,
    val size: Long,
    /** Lower-case hex. */
    val sha256: String,
    val releasedAt: String? = null,
)

/**
 * The public downloads manifest (`GET /v1/downloads` on CavChat's API, cavchat-cloud
 * `backend/internal/downloads`): `platforms[]` of `{id, kind, status, version, url, file_name,
 * size, sha256, released_at}`. The website reads the same manifest; the app takes only its own
 * platform's desktop entry and ignores what it does not know.
 */
object UpdateManifest {
    const val URL = "${AccountEndpoints.API}/v1/downloads"

    private val SHA256 = Regex("[0-9a-fA-F]{64}")
    private val FILE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

    /** The installer each platform takes. */
    private val EXTENSION = mapOf("macos" to ".dmg", "windows" to ".msi", "linux" to ".deb")

    /** Larger than any installer we publish (about 190 MB today), smaller than a mistake. */
    const val MAX_SIZE = 2L * 1024 * 1024 * 1024

    /** The manifest's id for this computer's OS, or null where there is no desktop app. */
    fun platformFor(osName: String): String? = when {
        osName.startsWith("Mac") -> "macos"
        osName.startsWith("Windows") -> "windows"
        osName.startsWith("Linux") -> "linux"
        else -> null
    }

    /**
     * [platform]'s release in the manifest [text], or null when it lists none that this app could
     * install: not a desktop entry, not `available`, a version that is not `x.y.z`, a file of
     * another kind or for another CPU than [osArch], no size, no sha256. A missing `url` is the
     * API's own download route next to [manifestUrl]. Only https URLs are taken, unless
     * [allowHttp] (a test manifest on this computer, debug builds only).
     */
    fun parse(text: String, platform: String, manifestUrl: String, osArch: String, allowHttp: Boolean = false): DesktopRelease? {
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val entry = (root["platforms"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.str("id") == platform } ?: return null
        if (entry.str("kind")?.let { it != "desktop" } == true) return null
        if (entry.str("status") != "available") return null
        val version = entry.str("version")?.trim() ?: return null
        if (!isVersion(version)) return null
        val fileName = entry.str("file_name") ?: return null
        if (!FILE_NAME.matches(fileName) || !fileName.lowercase().endsWith(EXTENSION[platform] ?: return null)) return null
        if (!archMatches(fileName, osArch)) return null
        val size = (entry["size"] as? JsonPrimitive)?.longOrNull ?: return null
        if (size <= 0 || size > MAX_SIZE) return null
        val sha256 = entry.str("sha256")?.takeIf { SHA256.matches(it) }?.lowercase() ?: return null
        val url = entry.str("url")?.takeIf { acceptedUrl(it, allowHttp) }
            ?: "${manifestUrl.substringBefore('?').trimEnd('/')}/$platform/file".takeIf { acceptedUrl(it, allowHttp) }
            ?: return null
        return DesktopRelease(platform, version, url, fileName, size, sha256, entry.str("released_at"))
    }

    /** Whether [version] is a semantic version (`0.1.2`, `1.0.0-rc.1`). */
    fun isVersion(version: String): Boolean = ServeLocator.compareVersions(version, version) != null

    /** Whether [candidate] is a newer version than [current]; false when either does not parse. */
    fun isNewer(candidate: String, current: String): Boolean = (ServeLocator.compareVersions(candidate, current) ?: 0) > 0

    /**
     * Whether the CPU an installer's name mentions (`arm64`, `aarch64`, `x64`, `amd64`, `x86_64`)
     * is this computer's; a name that mentions none fits any.
     */
    fun archMatches(fileName: String, osArch: String): Boolean {
        val tokens = fileName.lowercase().split('-', '_', '.').toSet()
        val named = when {
            tokens.any { it == "arm64" || it == "aarch64" } -> "arm64"
            tokens.any { it == "x64" || it == "amd64" } || "x86_64" in fileName.lowercase() -> "x64"
            else -> return true
        }
        val ours = when (osArch.lowercase()) {
            "aarch64", "arm64" -> "arm64"
            "amd64", "x86_64", "x64" -> "x64"
            else -> return false
        }
        return named == ours
    }

    private fun acceptedUrl(url: String, allowHttp: Boolean): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (u.host.isNullOrBlank()) return false
        return u.scheme == "https" || (allowHttp && u.scheme == "http")
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}
