package com.bitlakelab.cavchat.platform

import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlinx.io.readString
import kotlinx.io.writeString

/** Small file helpers over kotlinx-io, the same on every platform. Paths are absolute strings. */
object Files {
    fun exists(path: String): Boolean = SystemFileSystem.exists(Path(path))

    fun mkdirs(path: String) {
        SystemFileSystem.createDirectories(Path(path))
    }

    fun readText(path: String): String? = runCatching {
        SystemFileSystem.source(Path(path)).buffered().use { it.readString() }
    }.getOrNull()

    fun readBytes(path: String): ByteArray? = runCatching {
        SystemFileSystem.source(Path(path)).buffered().use { it.readByteArray() }
    }.getOrNull()

    /** Writes through a temporary file and a rename, so a crash never leaves half a file. */
    fun writeText(path: String, text: String) {
        val target = Path(path)
        target.parent?.let { SystemFileSystem.createDirectories(it) }
        val tmp = Path("$path.tmp")
        SystemFileSystem.sink(tmp).buffered().use { it.writeString(text) }
        SystemFileSystem.atomicMove(tmp, target)
    }

    fun writeBytes(path: String, bytes: ByteArray) {
        val target = Path(path)
        target.parent?.let { SystemFileSystem.createDirectories(it) }
        val tmp = Path("$path.tmp")
        SystemFileSystem.sink(tmp).buffered().use { it.write(bytes) }
        SystemFileSystem.atomicMove(tmp, target)
    }

    fun delete(path: String) {
        val p = Path(path)
        if (!SystemFileSystem.exists(p)) return
        if (SystemFileSystem.metadataOrNull(p)?.isDirectory == true) {
            SystemFileSystem.list(p).forEach { delete(it.toString()) }
        }
        SystemFileSystem.delete(p, mustExist = false)
    }

    fun list(path: String): List<String> = runCatching {
        SystemFileSystem.list(Path(path)).map { it.toString() }
    }.getOrDefault(emptyList())

    fun isDirectory(path: String): Boolean = SystemFileSystem.metadataOrNull(Path(path))?.isDirectory == true

    /** Moves [from] over [to], replacing it in one step where the file system allows. */
    fun move(from: String, to: String) {
        SystemFileSystem.atomicMove(Path(from), Path(to))
    }

    fun size(path: String): Long = SystemFileSystem.metadataOrNull(Path(path))?.size ?: 0L

    /** The bytes of every file under [path] (a file's own size when it is one). */
    fun treeSize(path: String): Long {
        val p = Path(path)
        val meta = SystemFileSystem.metadataOrNull(p) ?: return 0L
        if (!meta.isDirectory) return meta.size.coerceAtLeast(0L)
        return runCatching { SystemFileSystem.list(p) }.getOrDefault(emptyList()).sumOf { treeSize(it.toString()) }
    }

    fun join(vararg parts: String): String = parts.joinToString("/") { it.trimEnd('/') }
}
