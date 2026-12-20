package com.bitlakelab.cavchat.tools.converter

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * A cheap look at a model on disk, as `cavs-mesh import` will read it: the format from the
 * folder's files or the file's first bytes, the architecture and precision from `config.json` or
 * the GGUF header. Nothing is loaded.
 */
object ModelInspector {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    const val CANT_READ =
        "CAVS Mesh can't read this. Pick a Hugging Face or MLX folder, a GGUF file, a PyTorch model folder, " +
            "a nanoGPT ckpt.pt or a llama2.c .bin."

    fun inspect(path: File): ModelSource {
        val f = path.absoluteFile
        if (!f.exists()) return ModelSource(f.path, f.name, false, null, 0, problem = "It isn't there anymore. Pick it again.")
        return if (f.isDirectory) folder(f) else file(f)
    }

    private fun folder(dir: File): ModelSource {
        val files = dir.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        val config = files.firstOrNull { it.name == "config.json" && it.isFile }
        if (config == null) {
            // a folder around one model file: the file
            val single = files.filter { it.isFile && candidateFile(it) }
            if (single.size == 1) return file(single[0])
            return ModelSource(dir.path, dir.name, true, null, treeSize(dir), problem = "There's no model in this folder: a model folder has a config.json beside its weights.")
        }
        val c = runCatching { json.parseToJsonElement(config.readText()) as? JsonObject }.getOrNull()
        val safetensors = files.any { it.name.endsWith(".safetensors") }
        val torch = files.any { n -> n.name.let { it.endsWith(".bin") || it.endsWith(".pt") || it.endsWith(".pth") } }
        val size = treeSize(dir)
        val mlxBits = (c?.get("quantization") as? JsonObject)?.int("bits")
        val format = when {
            safetensors && c?.get("quantization") != null -> ModelFormat.Mlx
            safetensors -> ModelFormat.HuggingFace
            torch -> ModelFormat.PyTorch
            else -> return ModelSource(dir.path, dir.name, true, null, size, problem = "This folder has a config.json but no weights (.safetensors or .bin files).")
        }
        val text = c?.get("text_config") as? JsonObject
        val arch = (c?.get("architectures") as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
            ?: c?.str("model_type") ?: text?.str("model_type")
        val quant = (c?.get("quantization_config") as? JsonObject)
        val precision = when {
            mlxBits != null -> "$mlxBits-bit"
            quant != null -> listOfNotNull(quant.str("quant_method")?.uppercase(), quant.int("bits")?.let { "$it-bit" }).joinToString(" ").ifEmpty { null }
            else -> dtype(c?.str("torch_dtype") ?: c?.str("dtype") ?: text?.str("torch_dtype") ?: text?.str("dtype"))
        }
        return ModelSource(dir.path, dir.name, true, format, size, architecture = arch, precision = precision)
    }

    /** Files a folder may hold a model in, for a folder picked around one. */
    private fun candidateFile(f: File): Boolean {
        val n = f.name.lowercase()
        return n.endsWith(".gguf") || n == "ckpt.pt" || n.endsWith(".bin") && n != "tokenizer.bin" && isLlama2c(f)
    }

    private fun file(f: File): ModelSource {
        val head = ByteArray(28)
        val n = runCatching { f.inputStream().use { readFully(it, head) } }.getOrDefault(0)
        val base = ModelSource(f.path, f.name, false, null, f.length())
        return when {
            n >= 4 && head.copyOfRange(0, 4).contentEquals("GGUF".encodeToByteArray()) -> {
                val h = runCatching { GgufHeader.read(f) }.getOrNull()
                base.copy(format = ModelFormat.Gguf, architecture = h?.architecture, precision = h?.fileType)
            }
            n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte() -> torchFile(f, base)
            f.name.endsWith(".safetensors") -> {
                val parent = f.parentFile
                if (parent != null && File(parent, "config.json").isFile) folder(parent)
                else base.copy(problem = "A .safetensors file alone can't be converted: pick its folder, with config.json and tokenizer.json.")
            }
            isLlama2c(f) -> {
                val p = llama2cParams(f)
                val tok = File(f.parentFile, "tokenizer.bin").takeIf { it.isFile && it != f }
                base.copy(
                    format = ModelFormat.Llama2c,
                    architecture = p?.let { "Llama · ${it.layers} layers, ${it.dim} wide" },
                    precision = "F32",
                    tokenizer = TokenizerNeed.Required,
                    tokenizerFound = tok?.path,
                    tokenizerHint = "llama2.c's tokenizer.bin",
                )
            }
            else -> base.copy(problem = CANT_READ)
        }
    }

    /** A PyTorch zip: nanoGPT's `ckpt.pt` (it has `model_args`), or a state dictionary alone. */
    private fun torchFile(f: File, base: ModelSource): ModelSource {
        val nano = runCatching {
            ZipFile(f).use { z ->
                val pkl = z.entries().asSequence().firstOrNull { it.name.endsWith("data.pkl") } ?: return@use false
                z.getInputStream(pkl).use { contains(it, "model_args".encodeToByteArray(), 64L shl 20) }
            }
        }.getOrDefault(false)
        if (!nano) {
            return base.copy(
                format = ModelFormat.PyTorch,
                problem = "A PyTorch checkpoint alone can't be converted: put it in a folder with its config.json and tokenizer.json, and pick the folder.",
            )
        }
        val dir = f.parentFile
        val meta = File(dir, "meta.pkl").isFile || File(dir, "data").listFiles()?.any { File(it, "meta.pkl").isFile } == true
        val tok = File(dir, "tokenizer.json").takeIf { it.isFile }
        return base.copy(
            format = ModelFormat.NanoGpt,
            architecture = "GPT-2",
            tokenizer = if (meta) TokenizerNeed.None else TokenizerNeed.Required,
            tokenizerFound = tok?.path,
            tokenizerHint = "GPT-2's tokenizer.json",
        )
    }

    private class Llama2cParams(val dim: Int, val layers: Int)

    /** llama2.c's header: seven int32s that make sense together, and a size that fits them. */
    private fun llama2cParams(f: File): Llama2cParams? {
        val b = ByteArray(28)
        if (runCatching { f.inputStream().use { readFully(it, b) } }.getOrDefault(0) < 28) return null
        fun i(k: Int) = (b[k * 4].toInt() and 0xff) or ((b[k * 4 + 1].toInt() and 0xff) shl 8) or
            ((b[k * 4 + 2].toInt() and 0xff) shl 16) or ((b[k * 4 + 3].toInt() and 0xff) shl 24)
        val dim = i(0); val hidden = i(1); val layers = i(2); val heads = i(3); val kv = i(4); val vocab = kotlin.math.abs(i(5)); val seq = i(6)
        val sane = dim in 1..65_536 && hidden in 1..262_144 && layers in 1..512 && heads in 1..dim && dim % heads == 0 &&
            kv in 1..heads && heads % kv == 0 && vocab in 1..1_000_000 && seq in 1..1_000_000
        if (!sane) return null
        // at least the token embeddings and one layer's attention, as f32
        val least = 28L + 4L * (vocab.toLong() * dim + layers.toLong() * dim * dim)
        return if (f.length() >= least) Llama2cParams(dim, layers) else null
    }

    private fun isLlama2c(f: File) = f.name.lowercase().endsWith(".bin") && llama2cParams(f) != null

    private fun dtype(d: String?): String? = when (d?.lowercase()) {
        null -> null
        "bfloat16" -> "BF16"
        "float16", "half" -> "F16"
        "float32", "float" -> "F32"
        else -> d
    }

    private fun readFully(input: InputStream, into: ByteArray): Int {
        var off = 0
        while (off < into.size) {
            val n = input.read(into, off, into.size - off)
            if (n < 0) break
            off += n
        }
        return off
    }

    private fun contains(input: InputStream, needle: ByteArray, limit: Long): Boolean {
        val buf = input.buffered()
        var matched = 0
        var read = 0L
        while (read < limit) {
            val b = buf.read()
            if (b < 0) return false
            read++
            matched = if (b.toByte() == needle[matched]) matched + 1 else if (b.toByte() == needle[0]) 1 else 0
            if (matched == needle.size) return true
        }
        return false
    }

    /** The bytes of every file under [dir], hidden ones left out (a model folder's download cache). */
    fun treeSize(dir: File): Long =
        dir.walkTopDown().onEnter { it == dir || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }.sumOf { it.length() }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
}

/** The few keys of a GGUF header the converter shows: the architecture and the file type. */
internal class GgufHeader(val architecture: String?, val name: String?, val fileType: String?) {
    companion object {
        /** llama.cpp's `general.file_type` values. */
        private val FILE_TYPES = mapOf(
            0 to "F32", 1 to "F16", 2 to "Q4_0", 3 to "Q4_1", 7 to "Q8_0", 8 to "Q5_0", 9 to "Q5_1", 10 to "Q2_K",
            11 to "Q3_K_S", 12 to "Q3_K_M", 13 to "Q3_K_L", 14 to "Q4_K_S", 15 to "Q4_K_M", 16 to "Q5_K_S", 17 to "Q5_K_M",
            18 to "Q6_K", 19 to "IQ2_XXS", 20 to "IQ2_XS", 21 to "Q2_K_S", 22 to "IQ3_XS", 23 to "IQ3_XXS", 24 to "IQ1_S",
            25 to "IQ4_NL", 26 to "IQ3_S", 27 to "IQ3_M", 28 to "IQ2_S", 29 to "IQ2_M", 30 to "IQ4_XS", 31 to "IQ1_M",
            32 to "BF16", 36 to "TQ1_0", 37 to "TQ2_0", 38 to "MXFP4",
        )

        fun read(f: File): GgufHeader = f.inputStream().buffered(1 shl 16).use { read(DataInputStream(it)) }

        /**
         * Reads key–value pairs until it has what it wants: `general.file_type` may come last,
         * after the tokenizer's arrays, which are skipped without being kept.
         */
        fun read(input: DataInputStream): GgufHeader {
            val r = Le(input)
            if (r.u32() != 0x46554747L) error("not a GGUF") // "GGUF", little-endian
            val version = r.u32()
            if (version == 1L) { r.u32(); r.u32() } else { r.u64() }
            val kvs = if (version == 1L) 1024L else r.u64()
            var arch: String? = null
            var name: String? = null
            var type: String? = null
            try {
                for (i in 0 until minOf(kvs, 4096L)) {
                    val key = r.str(version)
                    val t = r.u32().toInt()
                    when (key) {
                        "general.architecture" -> arch = r.value(t, version) as? String
                        "general.name" -> name = r.value(t, version) as? String
                        "general.file_type" -> type = (r.value(t, version) as? Number)?.toInt()?.let { FILE_TYPES[it] ?: "type $it" }
                        else -> r.skip(t, version)
                    }
                    if (arch != null && type != null && name != null) break
                }
            } catch (_: Exception) {
                // a header this does not follow: what was read so far
            }
            return GgufHeader(arch, name, type)
        }
    }

    private class Le(val input: DataInputStream) {
        fun u32(): Long = Integer.toUnsignedLong(Integer.reverseBytes(input.readInt()))
        fun u64(): Long = java.lang.Long.reverseBytes(input.readLong())
        fun str(version: Long): String {
            val n = if (version == 1L) u32() else u64()
            if (n < 0 || n > (1 shl 20)) error("a string of $n bytes")
            val b = ByteArray(n.toInt())
            input.readFully(b)
            return b.decodeToString()
        }

        fun skipStr(version: Long) {
            val n = if (version == 1L) u32() else u64()
            if (n < 0 || n > (1L shl 30)) error("a string of $n bytes")
            input.skipNBytes(n)
        }

        fun value(t: Int, version: Long): Any? = when (t) {
            0 -> input.readUnsignedByte()
            1 -> input.readByte().toInt()
            2 -> java.lang.Short.reverseBytes(input.readShort()).toInt() and 0xffff
            3 -> java.lang.Short.reverseBytes(input.readShort()).toInt()
            4 -> u32()
            5 -> Integer.reverseBytes(input.readInt())
            6 -> java.lang.Float.intBitsToFloat(Integer.reverseBytes(input.readInt()))
            7 -> input.readUnsignedByte() != 0
            8 -> str(version)
            10, 11 -> u64()
            12 -> java.lang.Double.longBitsToDouble(java.lang.Long.reverseBytes(input.readLong()))
            9 -> { skip(9, version); null }
            else -> error("value type $t")
        }

        fun skip(t: Int, version: Long) {
            when (t) {
                0, 1, 7 -> input.skipNBytes(1)
                2, 3 -> input.skipNBytes(2)
                4, 5, 6 -> input.skipNBytes(4)
                10, 11, 12 -> input.skipNBytes(8)
                8 -> skipStr(version)
                9 -> {
                    val inner = u32().toInt()
                    val count = if (version == 1L) u32() else u64()
                    if (inner == 8) { var k = 0L; while (k < count) { skipStr(version); k++ } }
                    else {
                        val size = when (inner) { 0, 1, 7 -> 1L; 2, 3 -> 2L; 4, 5, 6 -> 4L; 10, 11, 12 -> 8L; else -> error("array of $inner") }
                        input.skipNBytes(count * size)
                    }
                }
                else -> error("value type $t")
            }
        }
    }
}
