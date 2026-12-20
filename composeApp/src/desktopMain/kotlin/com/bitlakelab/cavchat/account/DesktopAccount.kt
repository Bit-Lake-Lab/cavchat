package com.bitlakelab.cavchat.account

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/** The desktop app (macOS, Windows, Linux) to the account. */
class DesktopAccountPlatform(
    private val dataDir: String,
    private val osName: String = System.getProperty("os.name") ?: "",
) : AccountPlatform {
    override val client: String = when {
        osName.startsWith("Mac") -> "macos"
        osName.startsWith("Windows") -> "windows"
        else -> "linux"
    }

    // The desktop app has no app of its own in Firebase: it uses the web app's key.
    override val firebaseApiKey: String = WEB_API_KEY

    // Only a debug build (DesktopBuildConfig, set by the build: `gradle run`, never an installer)
    // takes other servers, or a test token, from its launch options, as on Android and iOS.
    override val allowsEndpointOverride: Boolean = com.bitlakelab.cavchat.DesktopBuildConfig.DEBUG

    override val secureStore: SecureStore = OwnerOnlyFileStore(File(dataDir, "account.json"))

    override fun secureStore(name: String): SecureStore = OwnerOnlyFileStore(File(dataDir, "$name.json"))

    override fun device(installationId: String, appVersion: String): DeviceInfo =
        DeviceInfo(installationId, client, computerName(), model(), osVersion(), appVersion)

    private fun computerName(): String = when (client) {
        "macos" -> command("scutil", "--get", "ComputerName")
        "windows" -> System.getenv("COMPUTERNAME")
        else -> System.getenv("HOSTNAME") ?: readFirstLine("/etc/hostname") ?: command("hostname")
    }?.takeIf { it.isNotBlank() }
        ?: runCatching { java.net.InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: when (client) { "macos" -> "Mac"; "windows" -> "Windows PC"; else -> "Linux computer" }

    private fun model(): String? = when (client) {
        "macos" -> command("sysctl", "-n", "hw.model")
        "linux" -> readFirstLine("/sys/devices/virtual/dmi/id/product_name")
        else -> null
    }

    private fun osVersion(): String {
        val version = System.getProperty("os.version").orEmpty()
        return when (client) {
            "macos" -> "macOS $version"
            "windows" -> "$osName ($version)"
            else -> File("/etc/os-release").takeIf { it.isFile }?.readLines()
                ?.firstOrNull { it.startsWith("PRETTY_NAME=") }?.substringAfter('=')?.trim('"')
                ?: "Linux $version"
        }
    }

    private fun readFirstLine(path: String): String? =
        runCatching { File(path).takeIf { it.isFile }?.readLines()?.firstOrNull()?.trim() }.getOrNull()?.takeIf { it.isNotBlank() }

    /** A command's first line of output, or null (missing, failing, slower than two seconds). */
    private fun command(vararg cmd: String): String? = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        if (!p.waitFor(2, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return null
        }
        if (p.exitValue() != 0) return null
        p.inputStream.bufferedReader().readLine()?.trim()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    companion object {
        const val WEB_API_KEY = "AIzaSyBiBq-4kbf40BjssewogGv7dGx1KcBX1Tg"
    }
}

/**
 * A file only its owner can read or write: POSIX mode 600 where the file system has it, an ACL
 * with the owner alone on Windows. Written to a temporary file first and moved into place.
 */
class OwnerOnlyFileStore(private val file: File) : SecureStore {
    override fun read(): String? = file.takeIf { it.isFile }?.readText()

    override fun write(value: String) {
        val dir = file.absoluteFile.parentFile.apply { mkdirs() }
        val tmp = File(dir, ".${file.name}.tmp")
        tmp.delete()
        createOwnerOnly(tmp)
        tmp.writeText(value)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    override fun clear() {
        file.delete()
    }

    private fun createOwnerOnly(f: File) {
        val path = f.toPath()
        if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
            Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            return
        }
        Files.createFile(path)
        runCatching {
            val view = Files.getFileAttributeView(path, AclFileAttributeView::class.java) ?: return@runCatching
            val owner = Files.getOwner(path)
            view.acl = listOf(
                AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                    .setPermissions(*AclEntryPermission.entries.toTypedArray()).build(),
            )
        }
    }
}
