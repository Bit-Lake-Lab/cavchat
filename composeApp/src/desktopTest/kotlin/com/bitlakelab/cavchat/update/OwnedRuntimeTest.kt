package com.bitlakelab.cavchat.update

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnedRuntimeTest {
    private val dir: File = Files.createTempDirectory("cavchat-owned").toFile()
    private val state = File(dir, "serve.json")
    private val root = File(dir, "CavChat.app").apply { mkdirs() }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun writeState(pid: Long) = state.writeText("""{"pid":$pid,"url":"http://127.0.0.1:1","token":"t","version":"0.9.0","api":1}""")

    @Test
    fun theRuntimeOfThisInstallation() {
        writeState(4242)
        val inBundle = "${root.canonicalPath}/Contents/app/resources/cavs-mesh"
        assertEquals(4242L, OwnedRuntime.pid(root, state, { if (it == 4242L) inBundle else null }, windows = false))
    }

    @Test
    fun leavesOtherRuntimesAlone() {
        writeState(4242)
        // CavCode's own binary, another CavChat, a process that is gone, no state file
        assertNull(OwnedRuntime.pid(root, state, { "/Users/me/.cavcode/bin/cavs-mesh" }, windows = false))
        assertNull(OwnedRuntime.pid(root, state, { "/Applications/CavChat.app/Contents/app/resources/cavs-mesh" }, windows = false))
        assertNull(OwnedRuntime.pid(root, state, { null }, windows = false))
        state.delete()
        assertNull(OwnedRuntime.pid(root, state, { "${root.canonicalPath}/x" }, windows = false))
        state.writeText("{not json")
        assertNull(OwnedRuntime.pid(root, state, { "${root.canonicalPath}/x" }, windows = false))
    }

    @Test
    fun underAFolderMeansInsideIt() {
        assertTrue(OwnedRuntime.isUnder("/opt/cavchat/lib/app/resources/cavs-mesh", "/opt/cavchat", windows = false))
        assertTrue(OwnedRuntime.isUnder("/opt/cavchat/lib/cavs-mesh", "/opt/cavchat/", windows = false))
        assertFalse(OwnedRuntime.isUnder("/opt/cavchat2/lib/cavs-mesh", "/opt/cavchat", windows = false))
        assertFalse(OwnedRuntime.isUnder("/opt/cavchat", "/opt/cavchat", windows = false))
        assertFalse(OwnedRuntime.isUnder("/Opt/CavChat/lib/cavs-mesh", "/opt/cavchat", windows = false))
        assertFalse(OwnedRuntime.isUnder("/x", "", windows = false))
        assertTrue(OwnedRuntime.isUnder("C:\\PROGRAM FILES\\CavChat\\app\\resources\\cavs-mesh.exe", "C:\\Program Files\\CavChat", windows = true))
        assertFalse(OwnedRuntime.isUnder("C:\\Users\\me\\.local\\share\\cavchat\\runtime\\bin\\cavs-mesh.exe", "C:\\Program Files\\CavChat", windows = true))
    }

    @Test
    fun stopEndsTheProcess() {
        if (System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        val p = ProcessBuilder("sleep", "60").start()
        assertTrue(OwnedRuntime.stop(p.pid(), timeoutMs = 5_000))
        assertTrue(p.waitFor(5, TimeUnit.SECONDS))
        // one that is already gone
        assertTrue(OwnedRuntime.stop(p.pid()))
    }
}
