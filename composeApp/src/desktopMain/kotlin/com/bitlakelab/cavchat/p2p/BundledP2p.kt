package com.bitlakelab.cavchat.p2p

import com.bitlakelab.cavchat.BuildConfig
import com.bitlakelab.cavchat.engine.serve.BundledMesh
import java.io.File
import java.security.MessageDigest

/**
 * The `cavchat-p2p` sidecar the desktop app carries in its resources
 * (`compose.application.resources.dir`), put there by the build from `composeApp/p2p.json`.
 *
 * Every start checks the file against the sha256 compiled into the app ([BuildConfig.P2P_SHA256])
 * and runs it by its absolute path with an almost empty environment: whatever replaced or wraps
 * the binary does not get the device key. `CAVCHAT_P2P_BIN` names another binary for development,
 * checked against `CAVCHAT_P2P_SHA256` when that is set.
 */
object BundledP2p {
    fun fileName(osName: String = System.getProperty("os.name").orEmpty()) =
        if (osName.startsWith("Windows")) "cavchat-p2p.exe" else "cavchat-p2p"

    /** Where the binary is and the sha256 it must have (null: no check, a development override). */
    data class Located(val file: File, val sha256: String?)

    fun locate(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
        spare: () -> File,
    ): Located? {
        env("CAVCHAT_P2P_BIN")?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path).absoluteFile.takeIf { it.isFile } ?: return null
            return Located(f, env("CAVCHAT_P2P_SHA256")?.takeIf { it.isNotBlank() }?.lowercase())
        }
        val expected = BuildConfig.P2P_SHA256.takeIf { it.isNotBlank() } ?: return null
        val dir = property("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File) ?: return null
        val f = File(dir, fileName(property("os.name").orEmpty())).absoluteFile.takeIf { it.isFile } ?: return null
        return Located(BundledMesh.executable(f, BuildConfig.P2P_VERSION, spare), expected)
    }

    /** A factory that starts a new sidecar each time, or null when this installation has none. */
    fun factory(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
        spare: () -> File,
    ): P2pBackendFactory = P2pBackendFactory {
        val located = locate(env, property, spare) ?: return@P2pBackendFactory null
        if (located.sha256 != null && sha256(located.file) != located.sha256) return@P2pBackendFactory null
        SidecarBackend(start(located.file, env))
    }

    internal fun start(file: File, env: (String) -> String?): Process {
        val logging = env("CCP_LOG")?.takeIf { it.isNotBlank() }
        val builder = ProcessBuilder(file.absolutePath)
            .directory(file.parentFile)
            .redirectError(if (logging != null) ProcessBuilder.Redirect.INHERIT else ProcessBuilder.Redirect.DISCARD)
        builder.environment().apply {
            clear()
            putAll(minimalEnvironment(env, System.getProperty("os.name").orEmpty()))
            logging?.let { put("CCP_LOG", it) }
        }
        return builder.start()
    }

    /** What the sidecar needs from the environment: nothing on macOS and Linux; Windows' sockets need its system folder. */
    internal fun minimalEnvironment(env: (String) -> String?, osName: String): Map<String, String> {
        if (!osName.startsWith("Windows")) return emptyMap()
        return listOf("SystemRoot", "windir", "TEMP", "TMP").mapNotNull { k -> env(k)?.let { k to it } }.toMap()
    }

    internal fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
