package com.bitlakelab.cavchat.tools.converter

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import com.bitlakelab.cavchat.tools.DesktopDialogs
import com.bitlakelab.cavchat.tools.process.LineProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.awt.Desktop
import java.io.File
import java.net.URI

/**
 * The converter on a computer: `cavs-mesh import` from the binary the app carries, the system's
 * dialogs, files dropped from Finder or Explorer, and the folder converted models go to,
 * remembered in the app's `tools.json`.
 */
class DesktopConverter(
    /** The `cavs-mesh` binary; null when this build has none. */
    private val binary: () -> File?,
    dataDir: String,
    private val home: String = System.getProperty("user.home").orEmpty(),
    private val osName: String = System.getProperty("os.name").orEmpty(),
    /** How often progress is measured from the files `import` writes. */
    private val pollMs: Long = 400,
) : ConverterBackend {
    private val prefs = File(dataDir, "tools.json")

    override suspend fun inspect(path: String): ModelSource = withContext(Dispatchers.IO) { ModelInspector.inspect(File(path)) }

    override fun destination(): String =
        readPrefs()["converter_destination"]?.takeIf { it.isNotBlank() } ?: File(home, "Documents/CavChat/Converted").path

    override fun rememberDestination(path: String) {
        val o = readPrefs().toMutableMap().apply { put("converter_destination", path) }
        runCatching {
            prefs.parentFile?.mkdirs()
            val tmp = File(prefs.path + ".tmp")
            tmp.writeText(JsonObject(o.mapValues { JsonPrimitive(it.value) }).toString())
            if (!tmp.renameTo(prefs)) { prefs.delete(); tmp.renameTo(prefs) }
        }
    }

    private fun readPrefs(): Map<String, String> = runCatching {
        (Json.parseToJsonElement(prefs.readText()) as JsonObject).mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    override fun repositoryIn(folder: String): String = repositoryFor(File(folder)).path

    override fun start(request: ConvertRequest): ConversionRun {
        val bin = binary() ?: error("CAVS Mesh is not in this build")
        return DesktopConversion(bin, request, pollMs)
    }

    override fun reveal(path: String) {
        val f = File(path)
        runCatching {
            val d = Desktop.getDesktop()
            when {
                d.isSupported(Desktop.Action.BROWSE_FILE_DIR) -> d.browseFileDirectory(f)
                osName.startsWith("Windows") -> ProcessBuilder("explorer.exe", "/select,", f.absolutePath).start()
                else -> d.open(if (f.isDirectory) f else f.parentFile)
            }
        }
    }

    override val revealLabel: String = when {
        osName.startsWith("Mac") -> "Show in Finder"
        osName.startsWith("Windows") -> "Show in Explorer"
        else -> "Show in folder"
    }

    override fun chooseModel(folder: Boolean): String? =
        if (folder) DesktopDialogs.chooseFolder("Choose a model folder")?.path
        else DesktopDialogs.chooseFile("Choose a model file", setOf("gguf", "pt", "pth", "bin", "safetensors"))?.path

    override fun chooseTokenizer(): String? = DesktopDialogs.chooseFile("Choose the tokenizer", setOf("json", "bin", "model"))?.path

    override fun chooseDestination(current: String): String? = DesktopDialogs.chooseFolder("Save converted models in", File(current))?.path

    @OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
    override fun dropTarget(onHover: (Boolean) -> Unit, onDrop: (String) -> Unit): Modifier = Modifier.dragAndDropTarget(
        shouldStartDragAndDrop = { it.dragData() is DragData.FilesList },
        target = object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) = onHover(true)
            override fun onExited(event: DragAndDropEvent) = onHover(false)
            override fun onEnded(event: DragAndDropEvent) = onHover(false)
            override fun onDrop(event: DragAndDropEvent): Boolean {
                onHover(false)
                val uri = (event.dragData() as? DragData.FilesList)?.readFiles()?.firstOrNull() ?: return false
                val path = runCatching { File(URI(uri)).path }.getOrNull() ?: return false
                onDrop(path)
                return true
            }
        },
    )

    companion object {
        /** The name of the folder made inside a picked folder that holds other files. */
        const val REPOSITORY_FOLDER = "CAVS DB models"

        /**
         * [folder] when it is new, empty or a CAVS DB repository (`superblock.json`); otherwise a
         * repository inside it, so models never land among other files.
         */
        fun repositoryFor(folder: File): File {
            if (!folder.exists() || File(folder, "superblock.json").isFile) return folder
            val others = folder.listFiles()?.filter { it.name != ".DS_Store" && it.name != "Thumbs.db" }.orEmpty()
            return if (others.isEmpty()) folder else File(folder, REPOSITORY_FOLDER)
        }
    }
}

/**
 * One `cavs-mesh import`. Progress comes from what it writes: the GGUF it converts into (beside
 * the repository, in `.cavs-mesh-import-*`) against the size it announced, then the repository
 * growing by that much. Cancel stops the process tree and removes what it made: its scratch
 * folder, and the repository when this run created it.
 */
internal class DesktopConversion(
    private val binary: File,
    private val request: ConvertRequest,
    private val pollMs: Long,
) : ConversionRun {
    @Volatile private var process: LineProcess? = null
    @Volatile private var cancelled = false

    override fun cancel() {
        cancelled = true
        process?.stop()
    }

    override val updates: Flow<ConvertUpdate> = channelFlow {
        val repo = File(request.repository).absoluteFile
        val parent = repo.parentFile ?: File(".").absoluteFile
        val repoExisted = repo.exists()
        fun scratch() = parent.listFiles { f -> f.isDirectory && f.name.startsWith(SCRATCH) }?.toSet().orEmpty()
        val scratchBefore = scratch()
        val repoBefore = if (repoExisted) ModelInspector.treeSize(repo) else 0L
        // a GGUF kept as it is goes in as it is: no conversion, straight to the repository
        val asIs = request.source.format == ModelFormat.Gguf && request.type == "keep" && "-of-" !in request.source.title
        runCatching { parent.mkdirs() }

        val p = try {
            LineProcess.start(listOf(binary.path) + ImportCommand.args(request), directory = parent)
        } catch (e: Exception) {
            send(ConvertUpdate.Failed("CAVS Mesh couldn't start: ${e.message}", e.toString()))
            return@channelFlow
        }
        process = p
        if (cancelled) p.stop()
        send(ConvertUpdate.Progress(ConvertPhase.Reading, null))

        var phase = ConvertPhase.Reading
        var planned: ImportCommand.Line.Planned? = null
        var stored: ImportCommand.Line? = null
        var command: String? = null
        var failure: String? = null

        val watcher = launch {
            while (true) {
                delay(pollMs)
                val total = planned?.bytes?.takeIf { it > 0 } ?: continue
                val done = when (phase) {
                    ConvertPhase.Converting -> (scratch() - scratchBefore).sumOf { d -> d.listFiles()?.sumOf { it.length() } ?: 0L }
                    ConvertPhase.Saving -> (if (repo.exists()) ModelInspector.treeSize(repo) else 0L) - repoBefore
                    ConvertPhase.Reading -> continue
                }
                send(ConvertUpdate.Progress(phase, (done.toFloat() / total).coerceIn(0f, 0.99f), total, planned?.tensors))
            }
        }

        p.output.collect { line ->
            when (val l = ImportCommand.parse(line.text)) {
                is ImportCommand.Line.Planned -> {
                    planned = l
                    phase = if (asIs) ConvertPhase.Saving else ConvertPhase.Converting
                    send(ConvertUpdate.Progress(phase, 0f, l.bytes, l.tensors))
                }
                is ImportCommand.Line.Converting -> send(ConvertUpdate.Progress(ConvertPhase.Converting, l.percent / 100f, planned?.bytes, planned?.tensors))
                is ImportCommand.Line.Converted -> {
                    phase = ConvertPhase.Saving
                    send(ConvertUpdate.Progress(phase, 0f, planned?.bytes, planned?.tensors))
                }
                is ImportCommand.Line.Stored, is ImportCommand.Line.Unchanged -> stored = l
                is ImportCommand.Line.Command -> command = l.command
                is ImportCommand.Line.Failed -> failure = l.message
                null -> Unit
            }
        }
        val code = p.exitCode()
        watcher.cancel()

        when {
            cancelled -> {
                // what this run made: its scratch folder, and the repository if it was new
                (scratch() - scratchBefore).forEach { runCatching { it.deleteRecursively() } }
                if (!repoExisted) runCatching { repo.deleteRecursively() }
                send(ConvertUpdate.Cancelled)
            }
            code == 0 && command != null -> {
                val s = stored
                val (reference, version, unchanged, seconds) = when (s) {
                    is ImportCommand.Line.Stored -> Quad(s.reference, s.version, false, s.seconds)
                    is ImportCommand.Line.Unchanged -> Quad(s.reference, s.version, true, null)
                    else -> Quad(request.name, 0, false, null)
                }
                val type = planned?.precision?.takeIf { it != "its own precision" } ?: request.source.precision
                send(
                    ConvertUpdate.Finished(
                        ConvertResult(
                            reference = reference, version = version, repository = repo.path,
                            bytesBefore = request.source.bytes, bytesAfter = planned?.bytes, precision = type,
                            command = command!!, unchanged = unchanged, seconds = seconds,
                        ),
                    ),
                )
            }
            else -> {
                (scratch() - scratchBefore).forEach { runCatching { it.deleteRecursively() } }
                send(ConvertUpdate.Failed(failure ?: "cavs-mesh import ended with code $code", p.details()))
            }
        }
    }.flowOn(Dispatchers.IO)

    private data class Quad(val reference: String, val version: Int, val unchanged: Boolean, val seconds: Double?)

    companion object {
        const val SCRATCH = ".cavs-mesh-import-"
    }
}
