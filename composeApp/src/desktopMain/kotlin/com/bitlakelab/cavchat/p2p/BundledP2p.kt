package com.bitlakelab.cavchat.p2p

import com.bitlakelab.cavchat.BuildConfig
import com.bitlakelab.cavchat.DesktopBuildConfig
import java.io.File
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest

/**
 * The `cavchat-p2p` sidecar the desktop app carries in its resources
 * (`compose.application.resources.dir`), put there by the build from `composeApp/p2p.json`.
 *
 * Every start copies the binary into a folder only this user can open, hashing the bytes as they
 * are written, and runs the copy only when they match the sha256 compiled into the app
 * ([BuildConfig.P2P_SHA256]): what runs is what was checked, whatever happens to the original
 * meanwhile. The copy keeps one path per pinned binary, so a firewall rule for it holds across
 * runs. It runs by its absolute path with an almost empty environment: whatever replaced or wraps
 * the binary does not get the device key. A debug build ([DesktopBuildConfig.DEBUG]) can run
 * another binary named by `CAVCHAT_P2P_BIN`, checked against `CAVCHAT_P2P_SHA256` when that is
 * set; a release build ignores both.
 */
object BundledP2p {
    fun fileName(osName: String = System.getProperty("os.name").orEmpty()) =
        if (osName.startsWith("Windows")) "cavchat-p2p.exe" else "cavchat-p2p"

    /** Where the binary is and the sha256 it must have (null: no check, a development override). */
    data class Located(val file: File, val sha256: String?)

    fun locate(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
        debug: Boolean = DesktopBuildConfig.DEBUG,
    ): Located? {
        if (debug) {
            env("CAVCHAT_P2P_BIN")?.takeIf { it.isNotBlank() }?.let { path ->
                val f = File(path).absoluteFile.takeIf { it.isFile } ?: return null
                return Located(f, env("CAVCHAT_P2P_SHA256")?.takeIf { it.isNotBlank() }?.lowercase())
            }
        }
        val expected = BuildConfig.P2P_SHA256.takeIf { it.isNotBlank() } ?: return null
        val dir = property("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File) ?: return null
        val f = File(dir, fileName(property("os.name").orEmpty())).absoluteFile.takeIf { it.isFile } ?: return null
        return Located(f, expected)
    }

    /**
     * A factory that starts a new sidecar each time, from a private copy under [spare], or opens
     * nothing when this installation has none or it does not match its hash.
     */
    fun factory(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
        spare: () -> File,
        debug: Boolean = DesktopBuildConfig.DEBUG,
    ): P2pBackendFactory = P2pBackendFactory {
        val located = locate(env, property, debug) ?: return@P2pBackendFactory null
        val copy = privateCopy(located.file, located.sha256, File(spare(), RUN_DIR)) ?: return@P2pBackendFactory null
        SidecarBackend(start(copy, env))
    }

    /** The folder under the factory's spare folder that holds the copies that run. */
    internal const val RUN_DIR = "cavchat-p2p-run"

    /**
     * Copies [source] into `[base]/<its sha256>/`, folders only this user can open, hashing the
     * bytes as they are written, and returns the copy, executable by its owner, when they hash to
     * [sha256] (or no hash is asked for), else null. The new copy replaces the last one at once;
     * where it cannot because that one still runs (Windows, an engine that is still exiting), the
     * last one is used only if it hashes to [sha256] too. Copies of other binaries are deleted.
     */
    internal fun privateCopy(source: File, sha256: String?, base: File): File? {
        val posix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
        fun ownerOnly(path: Path) {
            if (posix) Files.setPosixFilePermissions(path, OWNER_ONLY)
        }
        return try {
            Files.createDirectories(base.toPath())
            ownerOnly(base.toPath())
            val name = sha256?.take(16) ?: "unpinned"
            base.listFiles { f -> f.isDirectory && f.name != name }?.forEach { runCatching { it.deleteRecursively() } }
            val dir = base.toPath().resolve(name)
            Files.createDirectories(dir)
            ownerOnly(dir)
            val copy = dir.resolve(source.name)
            val tmp = dir.resolve(source.name + ".tmp")
            Files.deleteIfExists(tmp)
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                Files.newOutputStream(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            if (sha256 != null && hex(digest.digest()) != sha256) {
                Files.deleteIfExists(tmp)
                return null
            }
            if (posix) ownerOnly(tmp) else tmp.toFile().setExecutable(true, true)
            try {
                Files.move(tmp, copy, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: IOException) {
                Files.deleteIfExists(tmp)
                if (!Files.isRegularFile(copy) || (sha256 != null && sha256(copy.toFile()) != sha256)) return null
            }
            copy.toFile()
        } catch (_: Exception) {
            null
        }
    }

    private val OWNER_ONLY = PosixFilePermissions.fromString("rwx------")

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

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
        return hex(digest.digest())
    }
}
