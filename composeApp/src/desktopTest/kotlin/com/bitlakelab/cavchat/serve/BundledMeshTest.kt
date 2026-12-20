package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.engine.serve.BundledMesh
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundledMeshTest {
    private val dir = Files.createTempDirectory("cavchat-resources").toFile()

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun thePackagedBinaryWithItsPin() {
        val bin = File(dir, "cavs-mesh").apply { writeText("#!/bin/sh\n"); setExecutable(false, false) }
        File(dir, "cavs-mesh.json").writeText("""{"version":"0.7.0","commit":"abc1234","api":1}""")
        val props = mapOf("compose.application.resources.dir" to dir.path, "os.name" to "Mac OS X")
        val found = BundledMesh.find(env = { null }, property = props::get, spare = { File(dir, "spare") })!!
        assertEquals(bin, found.file)
        assertEquals("0.7.0", found.version)
        assertEquals(1, found.api)
        assertTrue(found.features.isEmpty())
        // packaging lost its mode: it is given back
        assertTrue(found.file.canExecute())
    }

    @Test
    fun thePinSaysWhatTheBinaryCanDo() {
        File(dir, "cavs-mesh").writeText("#!/bin/sh\n")
        File(dir, "cavs-mesh.json").writeText("""{"version":"0.8.0","commit":"abc1234","api":1,"features":["sources","range-install"]}""")
        val props = mapOf("compose.application.resources.dir" to dir.path, "os.name" to "Mac OS X")
        val found = BundledMesh.find(env = { null }, property = props::get, spare = { File(dir, "spare") })!!
        assertEquals(setOf("sources", "range-install"), found.features)
        // a development binary says it in the environment
        val env = mapOf("CAVCHAT_MESH_BIN" to File(dir, "cavs-mesh").path, "CAVCHAT_MESH_FEATURES" to "sources, range-install")
        assertEquals(setOf("sources", "range-install"), BundledMesh.find(env = env::get, property = { null })!!.features)
    }

    @Test
    fun aDevelopmentBinaryFromTheEnvironment() {
        val bin = File(dir, "my-mesh").apply { writeText("x") }
        val env = mapOf("CAVCHAT_MESH_BIN" to bin.path, "CAVCHAT_MESH_API" to "1")
        val found = BundledMesh.find(env = env::get, property = { null })!!
        assertEquals(bin, found.file)
        assertEquals(1, found.api)
        assertNull(BundledMesh.find(env = mapOf("CAVCHAT_MESH_BIN" to "/nope")::get, property = { null }))
        // nothing bundled (gradle run without resources, tests)
        assertNull(BundledMesh.find(env = { null }, property = { null }))
    }
}
