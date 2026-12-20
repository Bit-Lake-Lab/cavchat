package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.converter.ModelFormat
import com.bitlakelab.cavchat.tools.converter.ModelInspector
import com.bitlakelab.cavchat.tools.converter.TokenizerNeed
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelInspectorTest {
    private val dir = Files.createTempDirectory("cavchat-inspect").toFile().apply { deleteOnExit() }

    private fun folder(name: String, vararg files: Pair<String, String>): File =
        File(dir, name).apply { mkdirs(); files.forEach { (n, text) -> File(this, n).apply { parentFile.mkdirs() }.writeText(text) } }

    @Test
    fun aHuggingFaceFolder() {
        val f = folder(
            "gemma", "config.json" to """{"architectures":["Gemma3ForCausalLM"],"torch_dtype":"bfloat16","model_type":"gemma3_text"}""",
            "model.safetensors" to "x".repeat(1000), "tokenizer.json" to "{}", ".cache/huge" to "y".repeat(5000),
        )
        val s = ModelInspector.inspect(f)
        assertEquals(ModelFormat.HuggingFace, s.format)
        assertEquals("Gemma3ForCausalLM", s.architecture)
        assertEquals("BF16", s.precision)
        assertEquals(1002 + "{\"architectures\":[\"Gemma3ForCausalLM\"],\"torch_dtype\":\"bfloat16\",\"model_type\":\"gemma3_text\"}".length.toLong(), s.bytes)
        assertNull(s.problem)
        assertTrue(s.folder)
    }

    @Test
    fun anMlxFolderAndAPyTorchOne() {
        val mlx = ModelInspector.inspect(folder("mlx", "config.json" to """{"model_type":"qwen2","quantization":{"group_size":64,"bits":4}}""", "model.safetensors" to "x"))
        assertEquals(ModelFormat.Mlx, mlx.format)
        assertEquals("4-bit", mlx.precision)
        assertEquals("qwen2", mlx.architecture)
        assertTrue(mlx.quantized)
        val pt = ModelInspector.inspect(folder("pt", "config.json" to """{"architectures":["GPT2LMHeadModel"],"torch_dtype":"float32"}""", "pytorch_model.bin" to "x"))
        assertEquals(ModelFormat.PyTorch, pt.format)
        assertEquals("F32", pt.precision)
        val gptq = ModelInspector.inspect(folder("gptq", "config.json" to """{"quantization_config":{"quant_method":"gptq","bits":4}}""", "model.safetensors" to "x"))
        assertEquals("GPTQ 4-bit", gptq.precision)
    }

    @Test
    fun foldersThatAreNotModels() {
        val empty = ModelInspector.inspect(folder("notes", "readme.md" to "hello"))
        assertNull(empty.format)
        assertNotNull(empty.problem)
        val noWeights = ModelInspector.inspect(folder("cfg", "config.json" to "{}"))
        assertNotNull(noWeights.problem)
        val gone = ModelInspector.inspect(File(dir, "nothing-here"))
        assertNotNull(gone.problem)
    }

    @Test
    fun aGgufFileTellsItsArchitectureAndType() {
        val f = File(dir, "tiny.gguf").apply { writeBytes(gguf("llama", "Tiny", 7)) }
        val s = ModelInspector.inspect(f)
        assertEquals(ModelFormat.Gguf, s.format)
        assertEquals("llama", s.architecture)
        assertEquals("Q8_0", s.precision)
        assertTrue(s.quantized)
        assertEquals(false, s.folder)
        // a folder around one GGUF is that GGUF
        val around = File(dir, "around").apply { mkdirs() }
        File(around, "model.gguf").writeBytes(gguf("gemma3", "G", 1))
        val inner = ModelInspector.inspect(around)
        assertEquals(ModelFormat.Gguf, inner.format)
        assertEquals("F16", inner.precision)
        assertTrue(inner.path.endsWith("model.gguf"))
    }

    @Test
    fun aRealGgufWhenThereIsOne() {
        val f = File(System.getenv("CAVCHAT_TEST_GGUF") ?: "/Volumes/Data/iagallery/gguf/tiny-gemma4-mm-Q8_0.gguf")
        if (!f.isFile) return
        val s = ModelInspector.inspect(f)
        assertEquals(ModelFormat.Gguf, s.format)
        assertNotNull(s.architecture)
        assertNotNull(s.precision)
    }

    @Test
    fun aSafetensorsFileMeansItsFolder() {
        val f = folder("st", "config.json" to """{"architectures":["LlamaForCausalLM"]}""", "model.safetensors" to "x")
        val s = ModelInspector.inspect(File(f, "model.safetensors"))
        assertEquals(ModelFormat.HuggingFace, s.format)
        assertEquals(f.path, s.path)
        val alone = File(dir, "lonely.safetensors").apply { writeText("x") }
        assertNotNull(ModelInspector.inspect(alone).problem)
    }

    @Test
    fun aLlama2cCheckpointFindsItsTokenizer() {
        val d = File(dir, "l2c").apply { mkdirs() }
        val dim = 64; val layers = 5; val vocab = 512
        val header = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(dim); putInt(172); putInt(layers); putInt(8); putInt(4); putInt(vocab); putInt(512)
        }.array()
        val body = ByteArray(4 * (vocab * dim + layers * dim * dim))
        val f = File(d, "stories260K.bin").apply { writeBytes(header + body) }
        File(d, "tokenizer.bin").writeText("tok")
        val s = ModelInspector.inspect(f)
        assertEquals(ModelFormat.Llama2c, s.format)
        assertEquals(TokenizerNeed.Required, s.tokenizer)
        assertEquals(File(d, "tokenizer.bin").path, s.tokenizerFound)
        // too short for its header: not llama2.c
        val short = File(d, "short.bin").apply { writeBytes(header + ByteArray(100)) }
        assertNull(ModelInspector.inspect(short).format)
    }

    @Test
    fun aNanoGptCheckpointAndAStateDictionaryAlone() {
        val d = File(dir, "nano").apply { mkdirs() }
        val ckpt = File(d, "ckpt.pt").apply { writeBytes(zip("archive/data.pkl" to "...model_args...model...".encodeToByteArray())) }
        val s = ModelInspector.inspect(ckpt)
        assertEquals(ModelFormat.NanoGpt, s.format)
        assertEquals(TokenizerNeed.Required, s.tokenizer)
        File(d, "meta.pkl").writeText("chars")
        assertEquals(TokenizerNeed.None, ModelInspector.inspect(ckpt).tokenizer)
        val dict = File(d, "weights.pt").apply { writeBytes(zip("archive/data.pkl" to "state".encodeToByteArray())) }
        val sd = ModelInspector.inspect(dict)
        assertEquals(ModelFormat.PyTorch, sd.format)
        assertNotNull(sd.problem)
    }

    @Test
    fun anythingElseIsNotAModel() {
        val f = File(dir, "photo.jpg").apply { writeBytes(byteArrayOf(-1, -40, -1, -32, 0, 16)) }
        assertEquals(ModelInspector.CANT_READ, ModelInspector.inspect(f).problem)
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    /** A GGUF v3 header: a few general keys, then the tokenizer's array (which the reader never needs). */
    private fun gguf(arch: String, name: String, fileType: Int): ByteArray {
        val b = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        fun str(s: String) { val e = s.encodeToByteArray(); b.putLong(e.size.toLong()); b.put(e) }
        b.put("GGUF".encodeToByteArray()); b.putInt(3); b.putLong(0); b.putLong(5)
        str("general.architecture"); b.putInt(8); str(arch)
        str("general.alignment"); b.putInt(4); b.putInt(32)
        str("general.tags"); b.putInt(9); b.putInt(8); b.putLong(2); str("a"); str("b")
        str("general.name"); b.putInt(8); str(name)
        str("general.file_type"); b.putInt(4); b.putInt(fileType)
        return b.array().copyOf(b.position())
    }
}
