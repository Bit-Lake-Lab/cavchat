package com.bitlakelab.cavchat.tools.converter

import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.Flow

/** The formats `cavs-mesh import` reads. */
enum class ModelFormat(val label: String) {
    HuggingFace("Hugging Face"),
    Mlx("MLX"),
    Gguf("GGUF"),
    PyTorch("PyTorch"),
    NanoGpt("nanoGPT"),
    Llama2c("llama2.c"),
}

/** Whether a model needs a tokenizer besides itself (nanoGPT, llama2.c checkpoints). */
enum class TokenizerNeed { None, Required }

/** What the user picked, as far as a cheap look tells: the format, the size, the architecture. */
data class ModelSource(
    val path: String,
    /** The file or folder name, as shown. */
    val title: String,
    val folder: Boolean,
    val format: ModelFormat?,
    /** The bytes on disk: the file, or every file in the folder. */
    val bytes: Long,
    val architecture: String? = null,
    /** The precision its weights are in, as the model says (`BF16`, `Q8_0`, `4-bit`), when it says. */
    val precision: String? = null,
    val tokenizer: TokenizerNeed = TokenizerNeed.None,
    /** A tokenizer found beside the model (llama2.c's `tokenizer.bin`), offered first. */
    val tokenizerFound: String? = null,
    /** What the tokenizer is, in plain words, when one is needed. */
    val tokenizerHint: String? = null,
    /** Why this cannot be converted, in plain words; null when it can. */
    val problem: String? = null,
) {
    /** Whether the weights are quantized already: converting to a smaller type loses quality twice. */
    val quantized: Boolean
        get() = precision != null && precision.uppercase().let { p -> p.startsWith("Q") || p.endsWith("BIT") || p.startsWith("IQ") }
}

/** What to convert, how, and where to. */
data class ConvertRequest(
    val source: ModelSource,
    val name: String,
    /** `keep` or a llama.cpp file type (`Q4_K_M` …). */
    val type: String,
    /** The CAVS DB repository it is stored in. */
    val repository: String,
    val tokenizer: String? = null,
)

/** What the conversion is doing now. */
enum class ConvertPhase(val label: String) {
    Reading("Reading the model"),
    Converting("Converting"),
    Saving("Saving to the repository"),
}

/** A converted model. */
data class ConvertResult(
    /** Its reference in the repository (`name`, `name#q4_k_m`). */
    val reference: String,
    val version: Int,
    val repository: String,
    /** The model as picked. */
    val bytesBefore: Long,
    /** The converted model's size, as `import` reported it. */
    val bytesAfter: Long?,
    /** The precision it was written in (`Q4_K_M`, or the original's). */
    val precision: String?,
    /** The command that runs it, as `import` printed it. */
    val command: String,
    /** The repository held this version already: nothing new was stored. */
    val unchanged: Boolean = false,
    val seconds: Double? = null,
)

/** What a running conversion reports. */
sealed interface ConvertUpdate {
    /** [fraction] in 0..1 when the phase's share done is known. */
    data class Progress(val phase: ConvertPhase, val fraction: Float?, val outputBytes: Long? = null, val tensors: Int? = null) : ConvertUpdate
    data class Finished(val result: ConvertResult) : ConvertUpdate
    /** [message]: what `import` said; [details]: everything it wrote. */
    data class Failed(val message: String, val details: String) : ConvertUpdate
    data object Cancelled : ConvertUpdate
}

/** One conversion: its updates end with [ConvertUpdate.Finished], [ConvertUpdate.Failed] or [ConvertUpdate.Cancelled]. */
interface ConversionRun {
    val updates: Flow<ConvertUpdate>

    /** Stops it: the process and its children, and the partial output where it is safe to remove. */
    fun cancel()
}

/** The computer's side of the converter: files, dialogs and the `cavs-mesh` process. */
interface ConverterBackend {
    /** A cheap look at [path]: its format, size and architecture. */
    suspend fun inspect(path: String): ModelSource

    /** Where converted models go unless the user picks another folder: the last one used, or a default. */
    fun destination(): String

    fun rememberDestination(path: String)

    /**
     * The repository a conversion into the picked [folder] uses: [folder] itself when it is new,
     * empty or a CAVS DB repository already, else a folder inside it (a repository is a folder of
     * its own, not files mixed with others).
     */
    fun repositoryIn(folder: String): String

    fun start(request: ConvertRequest): ConversionRun

    /** Shows [path] in Finder, Explorer or the file manager. */
    fun reveal(path: String)

    /** What the button that does [reveal] says: "Show in Finder" … */
    val revealLabel: String get() = "Show in folder"

    /** The system's chooser for a model: a folder or a file; null when cancelled. Runs on the UI thread. */
    fun chooseModel(folder: Boolean): String?

    /** The system's chooser for a tokenizer file. */
    fun chooseTokenizer(): String?

    /** The system's chooser for the folder converted models go to. */
    fun chooseDestination(current: String): String?

    /** A modifier that takes a file or folder dropped on it; [onHover] while one is dragged over. */
    fun dropTarget(onHover: (Boolean) -> Unit, onDrop: (String) -> Unit): Modifier = Modifier
}
