package com.bitlakelab.cavchat.engine.serve

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * The `cavs-mesh` binary the app carries: the packaged app has it in its resources
 * (`compose.application.resources.dir`, put there by the build from `composeApp/mesh.json`,
 * with `cavs-mesh.json` beside it saying its version and API level). `CAVCHAT_MESH_BIN` names
 * another one (development), with `CAVCHAT_MESH_API` its API level.
 */
object BundledMesh {
    const val PIN_FILE = "cavs-mesh.json"

    fun fileName(osName: String = System.getProperty("os.name").orEmpty()) =
        if (osName.startsWith("Windows")) "cavs-mesh.exe" else "cavs-mesh"

    fun find(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
        /** Where a copy goes when the bundled file cannot be made executable in place. */
        spare: () -> File = { File(SharedRuntime.folder(), "bin") },
    ): MeshBinary? {
        env("CAVCHAT_MESH_BIN")?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path).takeIf { it.isFile } ?: return null
            val pin = pin(File(f.parentFile, PIN_FILE))
            return MeshBinary(f, pin?.first ?: "dev", env("CAVCHAT_MESH_API")?.toIntOrNull() ?: pin?.second ?: 0)
        }
        val dir = property("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File) ?: return null
        val f = File(dir, fileName(property("os.name").orEmpty())).takeIf { it.isFile } ?: return null
        val pin = pin(File(dir, PIN_FILE))
        val version = pin?.first ?: "unknown"
        return MeshBinary(executable(f, version, spare), version, pin?.second ?: 0)
    }

    /**
     * [f] made executable: packaging copies resources without their mode, and an installation the
     * user cannot write to keeps it that way; then a copy beside the shared runtime, made once.
     */
    internal fun executable(f: File, version: String, spare: () -> File): File {
        if (f.canExecute() || runCatching { f.setExecutable(true, false) }.getOrDefault(false) && f.canExecute()) return f
        val copy = File(spare(), "${f.nameWithoutExtension}-$version${if (f.extension.isEmpty()) "" else "." + f.extension}")
        if (!copy.isFile || copy.length() != f.length()) {
            copy.parentFile.mkdirs()
            val tmp = File(copy.parentFile, copy.name + ".tmp")
            f.copyTo(tmp, overwrite = true)
            tmp.setExecutable(true, false)
            if (!tmp.renameTo(copy)) { copy.delete(); tmp.renameTo(copy) }
        }
        return copy
    }

    /** `{"version", "commit", "api"}`: the version and the API level. */
    private fun pin(file: File): Pair<String, Int>? = runCatching {
        val o = Json.parseToJsonElement(file.readText()) as JsonObject
        (o.str("version") ?: "unknown") to (o.int("api") ?: 0)
    }.getOrNull()
}
