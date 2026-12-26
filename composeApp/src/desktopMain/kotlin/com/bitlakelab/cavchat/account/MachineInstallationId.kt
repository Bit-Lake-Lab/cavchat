package com.bitlakelab.cavchat.account

import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * The installation id of a new desktop install, made from the computer (cavchat-cloud docs/API.md,
 * device object), so that installing the app again on the same computer, or starting it with a new
 * data folder, keeps the same device in the account. CavCode makes its own the same way with the
 * product `cavcode`: the two apps on one computer stay two devices. An id already kept in the
 * settings is never replaced.
 */
object MachineInstallationId {
    /** This computer and user's id, or null when the computer's id cannot be read. */
    fun get(
        osName: String = System.getProperty("os.name").orEmpty(),
        user: String = System.getProperty("user.name").orEmpty(),
    ): String? = machineId(osName)?.let { derive("cavchat", it, user.trim()) }

    /**
     * SHA-256 of `cavchat-installation:v1:<product>:<machine id>:<OS user>` in base64url without
     * padding (43 characters). The machine id never leaves this function.
     */
    fun derive(product: String, machineId: String, user: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("cavchat-installation:v1:$product:$machineId:$user".toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    /** The IOPlatformUUID on macOS, the MachineGuid on Windows, /etc/machine-id (or D-Bus's copy) on Linux. */
    fun machineId(osName: String): String? = when {
        osName.startsWith("Mac") -> parseIoPlatformUuid(output("/usr/sbin/ioreg", "-rd1", "-c", "IOPlatformExpertDevice"))
        osName.startsWith("Windows") ->
            parseMachineGuid(output("reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid", "/reg:64"))
        else -> listOf("/etc/machine-id", "/var/lib/dbus/machine-id").firstNotNullOfOrNull { path ->
            normalize(runCatching { File(path).takeIf { it.isFile }?.readText() }.getOrNull())
        }
    }

    /** [raw] trimmed and in lower case when it looks like a machine id (16+ hex digits, not all the same). */
    fun normalize(raw: String?): String? {
        val id = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val hex = id.replace("-", "")
        if (hex.length < 16 || hex.any { it !in '0'..'9' && it !in 'a'..'f' } || hex.toSet().size < 2) return null
        return id
    }

    /** The IOPlatformUUID in `ioreg -rd1 -c IOPlatformExpertDevice` output. */
    fun parseIoPlatformUuid(text: String?): String? =
        text?.let { Regex("\"IOPlatformUUID\"\\s*=\\s*\"([^\"]+)\"").find(it)?.groupValues?.get(1) }?.let(::normalize)

    /** The MachineGuid in `reg query HKLM\SOFTWARE\Microsoft\Cryptography /v MachineGuid` output. */
    fun parseMachineGuid(text: String?): String? =
        text?.let { Regex("MachineGuid\\s+REG_SZ\\s+(\\S+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }?.let(::normalize)

    /** A command's output, or null (missing, failing, slower than two seconds). Its output is small. */
    private fun output(vararg cmd: String): String? = runCatching {
        val p = ProcessBuilder(*cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (!p.waitFor(2, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return null
        }
        if (p.exitValue() != 0) return null
        p.inputStream.bufferedReader().readText()
    }.getOrNull()
}
