package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.esp32.BundledEsp32
import com.bitlakelab.cavchat.tools.esp32.Esp32Commands
import com.bitlakelab.cavchat.tools.esp32.Esp32Event
import com.bitlakelab.cavchat.tools.esp32.Esp32Json
import com.bitlakelab.cavchat.tools.esp32.Esp32Step
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.ProcessEsp32Runner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Assume

/** The process side of Tools › ESP32, on a small shell script that answers as `cav-esp32 --json` does. */
class Esp32ProcessTest {
    private val dir: File = Files.createTempDirectory("esp32-tool").toFile()

    // the fake tools are shell scripts: Windows runs none of them
    @BeforeTest
    fun posixOnly() = Assume.assumeFalse("shell scripts", System.getProperty("os.name").startsWith("Windows"))

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** A stand-in tool: what it was run with goes to `args.log` (one line per run). */
    private fun tool(into: File = dir): File {
        val f = File(into, "cav-esp32")
        f.parentFile.mkdirs()
        f.writeText(
            """
            #!/bin/bash
            echo "$*" >> "${'$'}(dirname "${'$'}0")/args.log"
            echo "cav-esp32: $1" >&2
            case "$1" in
              ports) echo '{"event":"ports","ports":[{"port":"/dev/ttyUSB0","usb":{"product":"CP2102N"},"likely":true,"extra":1}]}' ;;
              probe) echo '{"event":"board","port":"/dev/ttyUSB0","chip":"esp32","flash_size":4194304,"supported":true,"system":{"name":"CavChat","firmware":"0.2.0"},"status":{"firmware":"0.2.0","model":null}}' ;;
              models) echo '{"event":"models","running":null,"store":[],"catalog":[{"id":"quijote-260k","name":"Quijote 260K","sample_prompt":"En un lugar","fits":true,"installed":false,"update":false}]}' ;;
              ask)
                n=0
                while [ ${'$'}n -lt 200 ]; do
                  echo '{"event":"token","text":" palabra"}'
                  n=${'$'}((n+1))
                  if read -t 1 line 2>/dev/null || read line; then
                    if [ "${'$'}line" = "stop" ]; then echo "{\"event\":\"done\",\"tokens\":${'$'}n,\"tok_s\":12.5,\"context\":30,\"stopped\":true}"; exit 0; fi
                  fi
                done
                echo '{"event":"done","tokens":200,"stopped":false}' ;;
              wifi)
                read pw
                if [ "${'$'}pw" = "right one" ]; then echo '{"event":"done","wifi":{"mode":"station","ssid":"Casa","ip":"10.0.0.9"}}'
                else echo '{"event":"error","code":"wifi_failed","message":"could not join"}'; exit 1; fi ;;
              flash) echo '{"event":"phase","phase":"connect"}'; sleep 30 ;;
              *) echo '{"event":"error","code":"io","message":"unknown"}'; exit 2 ;;
            esac
            """.trimIndent() + "\n",
        )
        f.setExecutable(true)
        return f
    }

    private fun sha256(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    private fun bundleDir(root: File, toolIn: File = root): File {
        tool(toolIn)
        File(root, "firmware").mkdirs()
        File(root, "firmware/firmware.json").writeText("""{"version":"0.2.0","chip":"esp32","segments":[]}""")
        File(root, "models/esp32/v1").mkdirs()
        File(root, "models/esp32/v1/catalog.json").writeText("{}")
        return root
    }

    @Test
    fun theRunnerStreamsStdoutAndKeepsStderrForDetails() = runBlocking {
        val runner = ProcessEsp32Runner { tool() }
        val run = runner.start(Esp32Commands.ports(), null)
        val events = run.stdout.mapNotNull(Esp32Json::parse).toList()
        val ports = assertIs<Esp32Event.Ports>(events.single())
        assertEquals("/dev/ttyUSB0", ports.ports.single().port)
        assertEquals(0, run.exitCode())
        assertContains(run.details(), "cav-esp32: ports")

        val bad = runner.start(listOf("nothing"), null)
        val last = bad.stdout.mapNotNull(Esp32Json::parse).toList().last()
        assertEquals(Esp32Event.Error("io", "unknown"), last)
        assertEquals(2, bad.exitCode())
    }

    @Test
    fun aStoryStopsOnAStopLine() = runBlocking {
        val run = ProcessEsp32Runner { tool() }.start(Esp32Commands.ask("/dev/ttyUSB0", "Once"), null)
        val events = async { run.stdout.mapNotNull(Esp32Json::parse).toList() }
        withTimeout(10_000) {
            // after the first token, stop
            while (!File(dir, "args.log").isFile) kotlinx.coroutines.delay(20)
            kotlinx.coroutines.delay(200)
            run.send("stop")
            val all = events.await()
            val done = assertIs<Esp32Event.Done>(all.last())
            assertEquals(true, done.ask?.stopped)
            assertEquals(12.5, done.ask?.tokensPerSecond)
            assertTrue(all.count { it is Esp32Event.Token } in 1..199)
        }
        assertEquals(0, run.exitCode())
    }

    @Test
    fun aWifiPasswordGoesToStdinNotTheArguments() = runBlocking {
        val runner = ProcessEsp32Runner { tool() }
        val ok = runner.start(Esp32Commands.wifiJoin("/dev/ttyUSB0", "Casa"), "right one")
        val done = assertIs<Esp32Event.Done>(ok.stdout.mapNotNull(Esp32Json::parse).toList().single())
        assertEquals("Casa", done.wifi?.ssid)
        assertEquals(0, ok.exitCode())
        val bad = runner.start(Esp32Commands.wifiJoin("/dev/ttyUSB0", "Casa"), "wrong")
        assertEquals("wifi_failed", (bad.stdout.mapNotNull(Esp32Json::parse).toList().single() as Esp32Event.Error).code)
        assertEquals(1, bad.exitCode())
        val log = File(dir, "args.log").readText()
        assertContains(log, "--password-stdin")
        assertFalse("right one" in log || "wrong" in log, log)
    }

    @Test
    fun cancelStopsTheTool() = runBlocking {
        val run = ProcessEsp32Runner { tool() }.start(Esp32Commands.flash("/dev/ttyUSB0", "/fw", eraseAll = false), null)
        val first = withTimeout(5_000) { run.stdout.first() }
        assertEquals(Esp32Event.Phase("connect"), Esp32Json.parse(first))
        val started = System.nanoTime()
        run.cancel()
        val code = withTimeout(10_000) { run.exitCode() }
        assertNotEquals(0, code)
        assertTrue(System.nanoTime() - started < 8_000_000_000L)
    }

    @Test
    fun theWizardOnTheProcessRunner() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = bundleDir(File(dir, "bundle"))
            val located = assertNotNull(BundledEsp32.locate(env = { if (it == "CAVCHAT_ESP32_DIR") root.path else null }, debug = true))
            val w = Esp32Wizard(BundledEsp32.bundle(located, spare = { File(dir, "spare") }), scope)
            w.lookAtPorts()
            val s = withTimeout(10_000) { w.state.first { it.catalog != null && it.task == null } }
            assertEquals("/dev/ttyUSB0", s.port)
            assertEquals(Esp32Step.Model, s.step)
            assertEquals("quijote-260k", s.selected)
            // it ran a private copy, with the bundled firmware and hub
            val log = File(dir, "spare/${BundledEsp32.RUN_DIR}").walk().first { it.name == "args.log" }.readText()
            assertContains(log, "models --json --port /dev/ttyUSB0 --hub ${File(root, "models").absolutePath}")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun locatesTheBundle() {
        val target = BundledEsp32.target()
        // a dist folder: the tool under its target
        val dist = bundleDir(File(dir, "dist/abc1234"), toolIn = File(dir, "dist/abc1234/$target"))
        val found = assertNotNull(BundledEsp32.locate(env = { if (it == "CAVCHAT_ESP32_DIR") dist.path else null }, debug = true))
        assertEquals(File(dist, "$target/cav-esp32").absoluteFile, found.tool)
        assertEquals("0.2.0", found.firmwareVersion)
        assertNull(found.sha256)
        // a release build ignores the variable and has no pin
        assertNull(BundledEsp32.locate(env = { if (it == "CAVCHAT_ESP32_DIR") dist.path else null }, debug = false, pinnedSha256 = ""))

        // the packaged app: <resources>/esp32/…, checked against the pinned hash
        val resources = File(dir, "resources")
        bundleDir(File(resources, BundledEsp32.DIR))
        val props = mapOf("compose.application.resources.dir" to resources.path, "os.name" to "Mac OS X", "os.arch" to "aarch64")
        val packaged = assertNotNull(BundledEsp32.locate(env = { null }, property = { props[it] }, debug = false, pinnedSha256 = "ab"))
        assertEquals("ab", packaged.sha256)
        // without the firmware it carries nothing
        File(resources, "esp32/firmware/firmware.json").delete()
        assertNull(BundledEsp32.locate(env = { null }, property = { props[it] }, debug = false, pinnedSha256 = "ab"))
        assertEquals("cav-esp32.exe", BundledEsp32.fileName("Windows 11"))
        assertEquals("windows-x64", BundledEsp32.target("Windows 11", "amd64"))
    }

    @Test
    fun aToolThatDoesNotMatchItsHashIsNotRun() {
        val root = bundleDir(File(dir, "bundle"))
        val tool = File(root, "cav-esp32")
        val bad = BundledEsp32.Located(tool, "0".repeat(64), File(root, "firmware"), File(root, "models"), "0.2.0")
        val runner = BundledEsp32.bundle(bad, spare = { File(dir, "spare") }).runner
        assertFailsWith<IllegalStateException> { runner.start(Esp32Commands.ports(), null) }

        val good = bad.copy(sha256 = sha256(tool))
        val run = BundledEsp32.bundle(good, spare = { File(dir, "spare2") }).runner.start(Esp32Commands.ports(), null)
        runBlocking { assertEquals(0, run.exitCode()) }
    }
}
