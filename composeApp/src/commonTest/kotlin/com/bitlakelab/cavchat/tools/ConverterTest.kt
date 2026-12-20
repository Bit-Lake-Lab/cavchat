package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.converter.ConversionRun
import com.bitlakelab.cavchat.tools.converter.ConvertPhase
import com.bitlakelab.cavchat.tools.converter.ConvertRequest
import com.bitlakelab.cavchat.tools.converter.ConvertResult
import com.bitlakelab.cavchat.tools.converter.ConvertUpdate
import com.bitlakelab.cavchat.tools.converter.ConverterBackend
import com.bitlakelab.cavchat.tools.converter.ConverterStage
import com.bitlakelab.cavchat.tools.converter.ImportCommand
import com.bitlakelab.cavchat.tools.converter.ModelConverter
import com.bitlakelab.cavchat.tools.converter.ModelFormat
import com.bitlakelab.cavchat.tools.converter.ModelNames
import com.bitlakelab.cavchat.tools.converter.ModelSource
import com.bitlakelab.cavchat.tools.converter.Precisions
import com.bitlakelab.cavchat.tools.converter.TokenizerNeed
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConverterTest {
    private val hf = ModelSource("/m/gemma-3-1b-it", "gemma-3-1b-it", true, ModelFormat.HuggingFace, 2_000_000_000, "Gemma3ForCausalLM", "BF16")

    @Test
    fun toolRoutes() {
        assertEquals(com.bitlakelab.cavchat.Route.Tools, com.bitlakelab.cavchat.Routes.parse("tools"))
        assertEquals(com.bitlakelab.cavchat.Route.Converter, com.bitlakelab.cavchat.Routes.parse("tools:converter"))
        assertNull(com.bitlakelab.cavchat.Routes.parse("tools:nothing"))
        assertEquals(
            listOf(com.bitlakelab.cavchat.Route.Home, com.bitlakelab.cavchat.Route.Tools, com.bitlakelab.cavchat.Route.Converter),
            com.bitlakelab.cavchat.Routes.backStack(com.bitlakelab.cavchat.Route.Converter),
        )
    }

    @Test
    fun importArgumentsNameTheRepositoryTheNameAndTheType() {
        val r = ConvertRequest(hf, "gemma-3-1b-it", "Q4_K_M", "/out/repo")
        assertEquals(
            listOf("import", "/m/gemma-3-1b-it", "--into", "/out/repo", "--name", "gemma-3-1b-it", "--type", "Q4_K_M"),
            ImportCommand.args(r),
        )
        val bin = ModelSource("/m/stories.bin", "stories.bin", false, ModelFormat.Llama2c, 1000, tokenizer = TokenizerNeed.Required)
        assertEquals(
            listOf("import", "/m/stories.bin", "--into", "/r", "--name", "stories", "--type", "keep", "--tokenizer", "/m/tokenizer.bin"),
            ImportCommand.args(ConvertRequest(bin, "stories", "keep", "/r", tokenizer = "/m/tokenizer.bin")),
        )
    }

    @Test
    fun readsWhatImportWrites() {
        // lines as cavs-mesh cf1ce56 writes them
        val planned = ImportCommand.parse("Hugging Face safetensors: 236 tensors, written in Q4_K_M: 235.2 MiB")
        assertIs<ImportCommand.Line.Planned>(planned)
        assertEquals(236, planned.tensors)
        assertEquals("Q4_K_M", planned.precision)
        assertEquals((235.2 * (1 shl 20)).toLong(), planned.bytes)
        val keep = ImportCommand.parse("GGUF: 318 tensors, written in its own precision: 68.5 MiB")
        assertIs<ImportCommand.Line.Planned>(keep)
        assertEquals("its own precision", keep.precision)
        assertEquals("GGUF", keep.from)
        val big = ImportCommand.parse("Hugging Face safetensors: 2012 tensors, written in its own precision: 9.54 GiB")
        assertIs<ImportCommand.Line.Planned>(big)
        assertEquals((9.54 * (1L shl 30)).toLong(), big.bytes)
        assertEquals(ImportCommand.Line.Converted(1.7), ImportCommand.parse("  converted in 1.7 s"))
        assertEquals(ImportCommand.Line.Converting(42), ImportCommand.parse("\r  converting:  42%"))
        val stored = ImportCommand.parse("fg270 (version 1): stored in /tmp/x/repo in 0.6 s (236 tensors; 80 objects new, 0 already there)")
        assertEquals(ImportCommand.Line.Stored("fg270", 1, "/tmp/x/repo", 0.6, 236), stored)
        assertEquals(
            ImportCommand.Line.Unchanged("fg270#q4_k_m", 2, "/tmp/My Models"),
            ImportCommand.parse("fg270#q4_k_m (version 2): already in /tmp/My Models, unchanged"),
        )
        assertEquals(ImportCommand.Line.Command("cavs-mesh run fg270 --source /tmp/x/repo"), ImportCommand.parse("cavs-mesh run fg270 --source /tmp/x/repo"))
        assertEquals(
            ImportCommand.Line.Failed("the model has no config.json in /m"),
            ImportCommand.parse("Error: the model has no config.json in /m"),
        )
        assertNull(ImportCommand.parse("--tensor-type attn=Q8_0: 12 tensors"))
        assertNull(ImportCommand.parse(""))
    }

    @Test
    fun errorsInPlainWords() {
        assertEquals(
            "The name can only have letters, digits and . _ - +",
            ImportCommand.explain("cavs: invalid input: model name 'my model': only ASCII letters, digits and . _ - / + are allowed"),
        )
        assertEquals("Pick the model's folder, not one file inside it.", ImportCommand.explain("unsupported: /m/model.safetensors: a safetensors file alone (convert its directory)"))
        assertTrue(ImportCommand.explain("writing x: No space left on device (os error 28)").startsWith("The disk is full"))
        assertTrue(ImportCommand.explain("x: Permission denied (os error 13)").startsWith("CavChat can't write there"))
        assertEquals("The conversion stopped with an error.", ImportCommand.explain("something new"))
    }

    @Test
    fun namesTheRepositoryTakes() {
        assertEquals("gemma-3-1b-it", ModelNames.from("gemma-3-1b-it"))
        assertEquals("tiny-gemma4-mm-Q8_0", ModelNames.from("tiny-gemma4-mm-Q8_0.gguf"))
        assertEquals("My-Model-v2", ModelNames.from("My Model (v2)"))
        assertEquals("Mi-modelo", ModelNames.from("Mi modelo ñ"))
        assertEquals("ckpt", ModelNames.from("ckpt.pt"))
        assertEquals("model", ModelNames.from("…"))
        assertTrue(ModelNames.valid("unsloth__gemma-3-1b-it"))
        assertFalse(ModelNames.valid("my model"))
        assertFalse(ModelNames.valid("-x"))
        assertFalse(ModelNames.valid(""))
    }

    @Test
    fun aQuantizedModelKeepsItsPrecisionByDefault() {
        assertEquals("Q4_K_M", Precisions.default(hf))
        assertEquals("keep", Precisions.default(hf.copy(format = ModelFormat.Gguf, precision = "Q8_0")))
        assertEquals("keep", Precisions.default(hf.copy(format = ModelFormat.Mlx, precision = "4-bit")))
        assertEquals("Q4_K_M", Precisions.default(hf.copy(format = ModelFormat.Gguf, precision = "F16")))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun picksConvertsAndShowsTheResult() = runTest(UnconfinedTestDispatcher()) {
        val backend = FakeBackend(hf)
        val converter = ModelConverter(backend, this, now = { 1_000 })
        assertEquals(ConverterStage.Pick, converter.state.value.stage)
        assertEquals("/docs/CavChat/Converted", converter.state.value.destination)
        converter.pick("/m/gemma-3-1b-it")
        val s = converter.state.value
        assertEquals(ConverterStage.Options, s.stage)
        assertEquals("gemma-3-1b-it", s.name)
        assertEquals("Q4_K_M", s.type)
        assertTrue(s.canConvert)

        converter.setName("bad name")
        assertFalse(converter.state.value.canConvert)
        converter.setName("gemma-small")
        converter.setType("Q8_0")
        converter.convert()
        assertEquals(ConverterStage.Converting, converter.state.value.stage)
        val request = backend.requests.single()
        assertEquals("gemma-small", request.name)
        assertEquals("Q8_0", request.type)
        assertEquals("/docs/CavChat/Converted", request.repository)

        backend.updates.send(ConvertUpdate.Progress(ConvertPhase.Converting, 0.5f, 1_000_000, 340))
        assertEquals(ConvertPhase.Converting, converter.state.value.phase)
        assertEquals(0.5f, converter.state.value.fraction)
        assertEquals(1_000_000, converter.state.value.outputBytes)
        val result = ConvertResult("gemma-small", 1, "/docs/CavChat/Converted", hf.bytes, 1_000_000, "Q8_0", "cavs-mesh run gemma-small --source /docs/CavChat/Converted")
        backend.updates.send(ConvertUpdate.Finished(result))
        backend.updates.close()
        assertEquals(ConverterStage.Done, converter.state.value.stage)
        assertEquals(result, converter.state.value.result)

        converter.reveal()
        assertEquals(listOf("/docs/CavChat/Converted"), backend.revealed)
        converter.startOver()
        assertEquals(ConverterStage.Pick, converter.state.value.stage)
        assertEquals("/docs/CavChat/Converted", converter.state.value.destination)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aFailureIsExplainedAndCancelGoesBackToTheOptions() = runTest(UnconfinedTestDispatcher()) {
        val backend = FakeBackend(hf)
        val converter = ModelConverter(backend, this)
        converter.pick("/m/gemma-3-1b-it")
        converter.convert()
        backend.updates.send(ConvertUpdate.Failed("writing x: No space left on device (os error 28)", "Error: writing x: No space left on device"))
        backend.updates.close()
        val failed = converter.state.value
        assertEquals(ConverterStage.Failed, failed.stage)
        assertEquals("The disk is full. Free some space, or save somewhere else.", failed.error)
        assertEquals("Error: writing x: No space left on device", failed.details)
        converter.backToOptions()
        assertEquals(ConverterStage.Options, converter.state.value.stage)

        backend.reset()
        converter.convert()
        converter.cancel()
        assertTrue(backend.cancelled)
        backend.updates.send(ConvertUpdate.Cancelled)
        backend.updates.close()
        assertEquals(ConverterStage.Options, converter.state.value.stage)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aCheckpointWithoutItsTokenizerWaitsForOne() = runTest(UnconfinedTestDispatcher()) {
        val bin = ModelSource("/m/model.bin", "model.bin", false, ModelFormat.Llama2c, 1000, tokenizer = TokenizerNeed.Required, tokenizerHint = "llama2.c's tokenizer.bin")
        val backend = FakeBackend(bin, tokenizer = "/m/tok.bin")
        val converter = ModelConverter(backend, this)
        converter.pick("/m/model.bin")
        assertTrue(converter.state.value.needsTokenizer)
        assertFalse(converter.state.value.canConvert)
        converter.chooseTokenizer()
        assertTrue(converter.state.value.canConvert)
        converter.convert()
        assertEquals("/m/tok.bin", backend.requests.single().tokenizer)
        backend.updates.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun somethingThatIsNotAModelCannotBeConverted() = runTest(UnconfinedTestDispatcher()) {
        val backend = FakeBackend(ModelSource("/m/notes.txt", "notes.txt", false, null, 10, problem = "CAVS Mesh can't read this."))
        val converter = ModelConverter(backend, this)
        converter.pick("/m/notes.txt")
        assertEquals(ConverterStage.Options, converter.state.value.stage)
        assertFalse(converter.state.value.canConvert)
        converter.convert()
        assertTrue(backend.requests.isEmpty())
    }

    private class FakeBackend(private val source: ModelSource, private val tokenizer: String? = null) : ConverterBackend {
        val requests = mutableListOf<ConvertRequest>()
        val revealed = mutableListOf<String>()
        var updates = Channel<ConvertUpdate>(Channel.UNLIMITED)
        var cancelled = false

        fun reset() {
            updates = Channel(Channel.UNLIMITED)
            cancelled = false
        }

        override suspend fun inspect(path: String) = source
        override fun destination() = "/docs/CavChat/Converted"
        override fun rememberDestination(path: String) = Unit
        override fun repositoryIn(folder: String) = folder
        override fun reveal(path: String) { revealed += path }
        override fun chooseModel(folder: Boolean): String? = null
        override fun chooseTokenizer(): String? = tokenizer
        override fun chooseDestination(current: String): String? = null
        override fun start(request: ConvertRequest): ConversionRun {
            requests += request
            val channel = updates
            return object : ConversionRun {
                override val updates = channel.consumeAsFlow()
                override fun cancel() { cancelled = true }
            }
        }
    }
}
