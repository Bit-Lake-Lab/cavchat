package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.converter.ConvertPhase
import com.bitlakelab.cavchat.tools.converter.ConvertRequest
import com.bitlakelab.cavchat.tools.converter.ConvertUpdate
import com.bitlakelab.cavchat.tools.converter.DesktopConverter
import com.bitlakelab.cavchat.tools.converter.ModelFormat
import com.bitlakelab.cavchat.tools.converter.ModelSource
import com.bitlakelab.cavchat.tools.process.LineProcess
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Assume

/** The converter's process side on stand-in `cavs-mesh` scripts that write what `import` writes. */
class DesktopConverterTest {
    private val dir = Files.createTempDirectory("cavchat-convert").toFile().apply { deleteOnExit() }
    private val source = ModelSource("/m/tiny", "tiny", true, ModelFormat.HuggingFace, 4L shl 20, precision = "BF16")

    // the fake converters are shell scripts: Windows runs none of them
    private fun script(name: String, body: String): File =
        File(dir, name).also { Assume.assumeFalse("shell scripts", System.getProperty("os.name").startsWith("Windows")) }.apply { writeText("#!/bin/sh\nrepo=\"\$4\"; name=\"\$6\"; parent=\$(dirname \"\$repo\")\n$body\n"); setExecutable(true) }

    @Test
    fun convertsWithProgressAndAResult() = runBlocking {
        val bin = script(
            "ok.sh",
            """
            echo "Hugging Face safetensors: 3 tensors, written in Q4_K_M: 1.0 MiB" >&2
            mkdir -p "${'$'}parent/.cavs-mesh-import-t1"
            dd if=/dev/zero of="${'$'}parent/.cavs-mesh-import-t1/${'$'}name.gguf" bs=1024 count=512 2>/dev/null
            sleep 0.5
            echo "  converted in 0.5 s" >&2
            rm -rf "${'$'}parent/.cavs-mesh-import-t1"
            mkdir -p "${'$'}repo/store"
            dd if=/dev/zero of="${'$'}repo/store/obj" bs=1024 count=700 2>/dev/null
            sleep 0.5
            echo "${'$'}name (version 1): stored in ${'$'}repo in 0.2 s (3 tensors; 3 objects new, 0 already there)" >&2
            echo "cavs-mesh run ${'$'}name --source ${'$'}repo"
            """.trimIndent(),
        )
        val repo = File(dir, "out/repo")
        val converter = DesktopConverter({ bin }, dir.path, pollMs = 100)
        val updates = withTimeout(20_000) { converter.start(ConvertRequest(source, "tiny", "Q4_K_M", repo.path)).updates.toList() }
        val progress = updates.filterIsInstance<ConvertUpdate.Progress>()
        assertEquals(ConvertPhase.Reading, progress.first().phase)
        assertTrue(progress.any { it.phase == ConvertPhase.Converting && (it.fraction ?: 0f) > 0.3f }, "progress from the GGUF being written: $progress")
        assertTrue(progress.any { it.phase == ConvertPhase.Saving && (it.fraction ?: 0f) > 0.5f }, "progress from the repository growing: $progress")
        val done = assertIs<ConvertUpdate.Finished>(updates.last()).result
        assertEquals("tiny", done.reference)
        assertEquals(1, done.version)
        assertEquals(1L shl 20, done.bytesAfter)
        assertEquals(4L shl 20, done.bytesBefore)
        assertEquals("Q4_K_M", done.precision)
        assertEquals("cavs-mesh run tiny --source ${repo.absolutePath}", done.command)
    }

    @Test
    fun cancelStopsTheProcessTreeAndRemovesWhatItMade() = runBlocking {
        val bin = script(
            "slow.sh",
            """
            echo "Hugging Face safetensors: 3 tensors, written in Q4_K_M: 1.0 MiB" >&2
            mkdir -p "${'$'}parent/.cavs-mesh-import-t2" "${'$'}repo"
            echo partial > "${'$'}parent/.cavs-mesh-import-t2/${'$'}name.gguf"
            sleep 30
            """.trimIndent(),
        )
        val kept = File(dir, "kept/.cavs-mesh-import-old").apply { mkdirs() }
        val repo = File(dir, "kept/repo")
        val run = DesktopConverter({ bin }, dir.path, pollMs = 100).start(ConvertRequest(source, "tiny", "Q4_K_M", repo.path))
        val all = async { run.updates.toList() }
        withTimeout(10_000) { while (!File(dir, "kept/.cavs-mesh-import-t2").exists()) delay(50) }
        delay(200)
        run.cancel()
        val updates = withTimeout(10_000) { all.await() }
        assertEquals(ConvertUpdate.Cancelled, updates.last())
        assertFalse(File(dir, "kept/.cavs-mesh-import-t2").exists(), "its scratch folder is removed")
        assertFalse(repo.exists(), "the repository it made is removed")
        assertTrue(kept.exists(), "another run's scratch folder stays")
    }

    @Test
    fun aFailureCarriesTheMessageAndTheDetails() = runBlocking {
        val bin = script(
            "full.sh",
            """
            echo "Hugging Face safetensors: 3 tensors, written in Q4_K_M: 1.0 MiB" >&2
            echo "Error: writing x.gguf: No space left on device (os error 28)" >&2
            exit 1
            """.trimIndent(),
        )
        val updates = withTimeout(10_000) {
            DesktopConverter({ bin }, dir.path).start(ConvertRequest(source, "tiny", "Q4_K_M", File(dir, "f/repo").path)).updates.toList()
        }
        val failed = assertIs<ConvertUpdate.Failed>(updates.last())
        assertEquals("writing x.gguf: No space left on device (os error 28)", failed.message)
        assertTrue("No space left" in failed.details)
    }

    @Test
    fun theFolderIsRememberedAndAFolderWithOtherFilesGetsOneInside() {
        val converter = DesktopConverter({ null }, File(dir, "data").path, home = "/Users/you")
        assertEquals(File("/Users/you", "Documents/CavChat/Converted").path, converter.destination())
        converter.rememberDestination("/Volumes/Models")
        assertEquals("/Volumes/Models", DesktopConverter({ null }, File(dir, "data").path).destination())

        val fresh = File(dir, "fresh")
        assertEquals(fresh.path, converter.repositoryIn(fresh.path))
        val empty = File(dir, "empty").apply { mkdirs(); File(this, ".DS_Store").writeText("") }
        assertEquals(empty.path, converter.repositoryIn(empty.path))
        val repo = File(dir, "repo").apply { mkdirs(); File(this, "superblock.json").writeText("{}") }
        assertEquals(repo.path, converter.repositoryIn(repo.path))
        val docs = File(dir, "docs").apply { mkdirs(); File(this, "letter.txt").writeText("hi") }
        assertEquals(File(docs, DesktopConverter.REPOSITORY_FOLDER).path, converter.repositoryIn(docs.path))
    }

    @Test
    fun aProcessReadLineByLineWithItsStdinAndItsChildren() = runBlocking {
        val echo = script("echo.sh", "read line; echo \"got:\$line\"; echo oops >&2; exit 3")
        val p = LineProcess.start(listOf(echo.path, "a", "b", "c", "d", "e"), firstLine = "secret")
        val lines = withTimeout(10_000) { p.output.toList() }
        assertTrue(lines.any { it.text == "got:secret" && !it.stderr })
        assertTrue(lines.any { it.text == "oops" && it.stderr })
        assertEquals(3, p.exitCode())
        assertEquals("oops\n", p.details())

        // a child it started goes with it
        val parent = script("parent.sh", "sleep 30 &\necho \$!\nwait")
        val q = LineProcess.start(listOf(parent.path))
        val child = withTimeout(10_000) {
            var pid: Long? = null
            q.output.collect { if (pid == null) { pid = it.text.trim().toLong(); q.stop(graceMs = 500) } }
            pid!!
        }
        withTimeout(10_000) { while (ProcessHandle.of(child).map { it.isAlive }.orElse(false)) delay(50) }
        assertFalse(q.alive)
    }
}
