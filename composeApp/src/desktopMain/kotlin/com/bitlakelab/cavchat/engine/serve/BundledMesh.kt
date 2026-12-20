package com.bitlakelab.cavchat.engine.serve

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * The `cavs-mesh` binary the app carries: the packaged app has it in its resources
 * (`compose.application.resources.dir`, put there by the build from `composeApp/mesh.json`,
 * with `cavs-mesh.json` beside it saying its version, API level and features). `CAVCHAT_MESH_BIN`
 * names another one (development), with `CAVCHAT_MESH_API` its API level and
 * `CAVCHAT_MESH_FEATURES` its features (comma-separated) when no `cavs-mesh.json` is beside it.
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
            val features = env("CAVCHAT_MESH_FEATURES")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            return MeshBinary(f, pin?.version ?: "dev", env("CAVCHAT_MESH_API")?.toIntOrNull() ?: pin?.api ?: 0, features ?: pin?.features.orEmpty())
        }
        val dir = property("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File) ?: return null
        val f = File(dir, fileName(property("os.name").orEmpty())).takeIf { it.isFile } ?: return null
        val pin = pin(File(dir, PIN_FILE))
        val version = pin?.version ?: "unknown"
        // the commit tells two builds of one version apart: the copy is made again for a new one
        val build = listOfNotNull(version, pin?.commit).joinToString("-")
        return MeshBinary(executable(f, build, spare), version, pin?.api ?: 0, pin?.features.orEmpty())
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

    private class Pin(val version: String, val commit: String?, val api: Int, val features: Set<String>)

    /** `{"version", "commit", "api", "features"}`: the version, the API level and the features. */
    private fun pin(file: File): Pin? = runCatching {
        val o = Json.parseToJsonElement(file.readText()) as JsonObject
        val features = (o["features"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.toSet()
        Pin(o.str("version") ?: "unknown", o.str("commit"), o.int("api") ?: 0, features)
    }.getOrNull()
}
