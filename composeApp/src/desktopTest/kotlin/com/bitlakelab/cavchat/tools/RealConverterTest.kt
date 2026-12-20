package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.converter.ConvertPhase
import com.bitlakelab.cavchat.tools.converter.ConvertRequest
import com.bitlakelab.cavchat.tools.converter.ConvertUpdate
import com.bitlakelab.cavchat.tools.converter.DesktopConverter
import com.bitlakelab.cavchat.tools.converter.ModelInspector
import com.bitlakelab.cavchat.tools.converter.ModelNames
import com.bitlakelab.cavchat.tools.converter.Precisions
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A real `cavs-mesh import`, when `CAVCHAT_MESH_BIN` names the binary: `CAVCHAT_CONVERT_INPUT`
 * (a model folder or file; default a small GGUF on the development machine) into a scratch
 * repository, with `CAVCHAT_CONVERT_TYPE` (default the one the app would pick).
 */
class RealConverterTest {
    @Test
    fun convertsARealModel() = runBlocking {
        val bin = System.getenv("CAVCHAT_MESH_BIN")?.let(::File)?.takeIf { it.canExecute() } ?: return@runBlocking
        val input = File(System.getenv("CAVCHAT_CONVERT_INPUT") ?: "/Volumes/Data/iagallery/gguf/tiny-gemma4-mm-Q8_0.gguf")
        if (!input.exists()) return@runBlocking
        val out = Files.createTempDirectory("cavchat-real-convert").toFile()
        try {
            val source = ModelInspector.inspect(input)
            val type = System.getenv("CAVCHAT_CONVERT_TYPE") ?: Precisions.default(source)
            val converter = DesktopConverter({ bin }, out.path, pollMs = 200)
            val repo = converter.repositoryIn(File(out, "Converted").path)
            val name = ModelNames.from(source.title)
            val started = System.nanoTime()
            val updates = withTimeout(30 * 60_000) { converter.start(ConvertRequest(source, name, type, repo)).updates.toList() }
            val done = assertIs<ConvertUpdate.Finished>(updates.last(), "$updates").result
            println("converted ${source.title} (${source.format}, ${source.bytes} bytes) to ${done.reference} ${done.precision}: ${done.bytesAfter} bytes in ${(System.nanoTime() - started) / 1_000_000} ms")
            println("phases: " + updates.filterIsInstance<ConvertUpdate.Progress>().map { "${it.phase}:${it.fraction?.let { f -> (f * 100).toInt() }}" }.distinct())
            assertEquals(name, done.reference)
            assertTrue(done.command.startsWith("cavs-mesh run $name --source "))
            assertTrue(File(repo, "superblock.json").isFile)
            assertTrue(updates.filterIsInstance<ConvertUpdate.Progress>().any { it.phase == ConvertPhase.Saving })
        } finally {
            out.deleteRecursively()
        }
    }
}
