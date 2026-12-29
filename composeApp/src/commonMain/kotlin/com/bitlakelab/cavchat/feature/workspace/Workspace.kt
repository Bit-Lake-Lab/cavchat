package com.bitlakelab.cavchat.feature.workspace

import com.bitlakelab.cavchat.platform.Files
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A file of a conversation: [path] inside its workspace, and how many times it was written. */
@Serializable
data class WorkspaceFile(val path: String, val version: Int, val size: Long, val updatedAt: Long) {
    val name: String get() = path.substringAfterLast('/')
    val kind: FileKind get() = FileKind.of(path)
}

class WorkspaceException(message: String) : Exception(message)

/**
 * A conversation's own folder, where its model writes files: `<conversation>/workspace/`, deleted
 * with it. `files/` holds the files as they are downloaded, `source/<path>/<version>` every text
 * the model wrote for them (an .xlsx is built from its rows), so an earlier version can come back.
 * Paths never leave the folder, and it has a limit of files and bytes.
 */
class Workspace(private val dir: String, private val now: () -> Long) {
    private val index = Files.join(dir, "index.json")
    private val json = Json { ignoreUnknownKeys = true }
    private var files: List<WorkspaceFile> =
        Files.readText(index)?.let { runCatching { json.decodeFromString(ListSerializer(WorkspaceFile.serializer()), it) }.getOrNull() }.orEmpty()

    fun list(): List<WorkspaceFile> = files

    fun find(path: String): WorkspaceFile? {
        val p = FileBlocks.clean(path) ?: return null
        return files.firstOrNull { it.path == p } ?: files.singleOrNull { it.path.equals(p, ignoreCase = true) }
    }

    /** Writes [content] (what the model wrote) as the next version of [path]; the same content again is not a new one. */
    fun write(path: String, content: String): WorkspaceFile {
        val p = find(path)?.path ?: FileBlocks.clean(path) ?: throw WorkspaceException("\u201C$path\u201D is not a file name this app can write")
        val old = files.firstOrNull { it.path == p }
        if (old != null && source(p) == content) return old
        if (old == null && files.size >= MAX_FILES) throw WorkspaceException("this chat already has $MAX_FILES files")
        if (content.length > MAX_SOURCE) throw WorkspaceException("the file is too large (over ${MAX_SOURCE / 1_000_000} MB)")
        val bytes = FileKind.build(p, content)
        if (files.sumOf { it.size } - (old?.size ?: 0) + bytes.size > MAX_BYTES) throw WorkspaceException("this chat's files would be over ${MAX_BYTES / 1_000_000} MB")
        val v = (old?.version ?: 0) + 1
        Files.writeText(sourcePath(p, v), content)
        Files.writeBytes(filePath(p), bytes)
        if (v > MAX_VERSIONS) Files.delete(sourcePath(p, v - MAX_VERSIONS))
        val f = WorkspaceFile(p, v, bytes.size.toLong(), now())
        save(files.filterNot { it.path == p } + f)
        return f
    }

    /** What the model wrote for [path], in its last version or in [version]. */
    fun source(path: String, version: Int? = null): String? =
        find(path)?.let { Files.readText(sourcePath(it.path, version ?: it.version)) }

    fun bytes(path: String): ByteArray? = find(path)?.let { Files.readBytes(filePath(it.path)) }

    /** Where [path] is on this device, to save or share it. */
    fun location(path: String): String? = find(path)?.let { filePath(it.path) }

    fun versions(path: String): List<Int> = find(path)?.let { f -> (1..f.version).filter { Files.exists(sourcePath(f.path, it)) } }.orEmpty()

    /** Replaces one exact piece of a file's text. */
    fun edit(path: String, old: String, new: String): WorkspaceFile {
        val s = source(path) ?: throw WorkspaceException("no file \u201C$path\u201D; the files are: ${files.joinToString { it.path }}")
        if (old.isEmpty()) throw WorkspaceException("old_text is empty")
        val at = s.indexOf(old)
        if (at < 0) throw WorkspaceException("old_text is not in $path: read the file and copy the piece exactly")
        if (s.indexOf(old, at + 1) >= 0) throw WorkspaceException("old_text is in $path more than once: give a longer piece")
        return write(path, s.replaceRange(at, at + old.length, new))
    }

    fun delete(path: String) {
        val f = find(path) ?: return
        Files.delete(filePath(f.path))
        Files.delete(Files.join(dir, "source", f.path))
        save(files.filterNot { it.path == f.path })
    }

    /** All the files in one archive, at a path the platform can save or share. */
    fun zip(name: String): String {
        val z = ZipWriter()
        files.forEach { f -> bytes(f.path)?.let { z.add(f.path, it) } }
        return Files.join(dir, name).also { Files.writeBytes(it, z.finish()) }
    }

    private fun filePath(p: String) = Files.join(dir, "files", p)
    private fun sourcePath(p: String, v: Int) = Files.join(dir, "source", p, "$v.txt")

    private fun save(list: List<WorkspaceFile>) {
        files = list
        Files.writeText(index, json.encodeToString(ListSerializer(WorkspaceFile.serializer()), list))
    }

    companion object {
        const val MAX_FILES = 200
        const val MAX_SOURCE = 4_000_000
        const val MAX_BYTES = 100_000_000L
        const val MAX_VERSIONS = 30
    }
}
