package com.bitlakelab.cavchat.tools.converter

/** A precision the converter offers, in plain words. */
data class PrecisionChoice(val type: String, val title: String, val detail: String)

object Precisions {
    val Keep = PrecisionChoice("keep", "Same as the original", "Stored as it is: same size, same quality")
    val Small = PrecisionChoice("Q4_K_M", "Smaller — 4-bit", "Q4_K_M · recommended: much smaller, a little less precise")
    val Balanced = PrecisionChoice("Q8_0", "Balanced — 8-bit", "Q8_0 · about half of 16-bit, close to the original")
    val Full = PrecisionChoice("F16", "Full — 16-bit", "F16 · the largest, the original's quality")

    val presets = listOf(Keep, Small, Balanced, Full)

    /** Every file type `import --type` takes, for the advanced list. */
    val all = listOf(
        "F32", "F16", "BF16", "Q8_0", "Q6_K", "Q5_K_M", "Q5_K_S", "Q5_1", "Q5_0",
        "Q4_K_M", "Q4_K_S", "Q4_1", "Q4_0", "Q3_K_L", "Q3_K_M", "Q3_K_S", "Q2_K",
    )

    /** What a new conversion starts with: the original's precision for a model quantized already, else 4-bit. */
    fun default(source: ModelSource): String = if (source.quantized) Keep.type else Small.type

    fun label(type: String): String = presets.firstOrNull { it.type == type }?.title ?: type
}

/** Names a CAVS DB repository takes: ASCII letters, digits and `. _ - +`. */
object ModelNames {
    private val allowed = Regex("^[A-Za-z0-9][A-Za-z0-9._+-]*$")

    fun valid(name: String): Boolean = name.length <= 128 && allowed.matches(name)

    /** [raw] (a file or folder name) made a name the repository takes. */
    fun from(raw: String): String {
        val base = raw.trim().let { n ->
            // a file's extension is not part of the model's name
            val dot = n.lastIndexOf('.')
            if (dot > 0 && n.substring(dot + 1).lowercase() in setOf("gguf", "pt", "bin", "pth", "safetensors")) n.substring(0, dot) else n
        }
        val cleaned = buildString {
            for (c in base) append(if (c.isLetterOrDigit() && c.code < 128 || c in "._+-") c else '-')
        }.replace(Regex("-{2,}"), "-").trim('-', '.', '_', '+')
        return cleaned.take(96).ifEmpty { "model" }
    }
}

/** `cavs-mesh import`: the arguments for a request, and what it writes back. */
object ImportCommand {
    fun args(request: ConvertRequest): List<String> = buildList {
        add("import")
        add(request.source.path)
        add("--into"); add(request.repository)
        add("--name"); add(request.name)
        add("--type"); add(request.type)
        request.tokenizer?.takeIf { it.isNotBlank() }?.let { add("--tokenizer"); add(it) }
    }

    /** A line of `import`'s output (stderr, but the last line, the command, is on stdout). */
    sealed interface Line {
        /** It read the model: [tensors] tensors, [bytes] once written in [precision]. */
        data class Planned(val from: String, val tensors: Int, val precision: String, val bytes: Long?) : Line
        /** A terminal's progress (not written when stderr is a pipe, but read when it is). */
        data class Converting(val percent: Int) : Line
        data class Converted(val seconds: Double) : Line
        data class Stored(val reference: String, val version: Int, val repository: String, val seconds: Double?, val tensors: Int?) : Line
        data class Unchanged(val reference: String, val version: Int, val repository: String) : Line
        data class Failed(val message: String) : Line
        data class Command(val command: String) : Line
    }

    private val planned = Regex("""^(.+?): (\d+) tensors, written in (.+?): ([\d.]+) ([KMGT]iB|B)\s*$""")
    private val converting = Regex("""converting:\s*(\d+)%""")
    private val converted = Regex("""^\s*converted in ([\d.]+) s\s*$""")
    private val stored = Regex("""^(\S+) \(version (\d+)\): stored in (.+) in ([\d.]+) s \((\d+) tensors;.*\)\s*$""")
    private val unchanged = Regex("""^(\S+) \(version (\d+)\): already in (.+), unchanged\s*$""")
    private val command = Regex("""^cavs-mesh run \S+ --source .+$""")

    fun parse(line: String): Line? {
        val l = line.substringAfterLast('\r').trimEnd()
        if (l.isBlank()) return null
        command.matchEntire(l)?.let { return Line.Command(l) }
        if (l.startsWith("Error: ")) return Line.Failed(l.removePrefix("Error: ").trim())
        planned.matchEntire(l)?.let { m ->
            val (from, tensors, precision, number, unit) = m.destructured
            return Line.Planned(from, tensors.toInt(), precision, size(number, unit))
        }
        converted.matchEntire(l)?.let { return Line.Converted(it.groupValues[1].toDouble()) }
        converting.find(l)?.let { return Line.Converting(it.groupValues[1].toInt()) }
        stored.matchEntire(l)?.let { m ->
            return Line.Stored(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3], m.groupValues[4].toDoubleOrNull(), m.groupValues[5].toIntOrNull())
        }
        unchanged.matchEntire(l)?.let { m -> return Line.Unchanged(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3]) }
        return null
    }

    private fun size(number: String, unit: String): Long? {
        val n = number.toDoubleOrNull() ?: return null
        val scale = when (unit) {
            "KiB" -> 1L shl 10
            "MiB" -> 1L shl 20
            "GiB" -> 1L shl 30
            "TiB" -> 1L shl 40
            else -> 1L
        }
        return (n * scale).toLong()
    }

    /** What went wrong, in plain words, from `import`'s error message. */
    fun explain(message: String): String {
        val m = message.lowercase()
        return when {
            "only ascii letters" in m || "model name" in m && "invalid" in m ->
                "The name can only have letters, digits and . _ - +"
            "no space left" in m || "disk full" in m -> "The disk is full. Free some space, or save somewhere else."
            "permission denied" in m || "read-only" in m || "operation not permitted" in m ->
                "CavChat can't write there. Pick another folder."
            "a safetensors file alone" in m -> "Pick the model's folder, not one file inside it."
            "state dictionary alone" in m -> "Put the checkpoint in a folder with its config.json and tokenizer.json, and pick the folder."
            "no config.json" in m -> "This folder has no config.json: it isn't a model folder CAVS Mesh can read."
            "tokenizer" in m -> "This model needs its tokenizer. Pick it, then try again."
            "no such file or directory" in m -> "The model isn't where it was. Pick it again."
            "not a model this reads" in m || "unsupported" in m -> "CAVS Mesh can't convert this model yet."
            else -> "The conversion stopped with an error."
        }
    }
}
