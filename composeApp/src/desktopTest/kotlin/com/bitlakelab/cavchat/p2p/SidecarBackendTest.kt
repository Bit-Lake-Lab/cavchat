package com.bitlakelab.cavchat.p2p

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The desktop sidecar: finding and checking it, and the real `cavchat-p2p` (0.2.0, from the dist
 * the build pins; skipped when it is not on this computer) through [SidecarBackend] and [P2pEngine].
 */
class SidecarBackendTest {
    private val dist = File(System.getProperty("cavchat.p2p.bin") ?: "/Volumes/Data/cavcode-dist/p2p/5571c79/darwin-arm64/cavchat-p2p")
    private val available get() = dist.isFile && System.getProperty("os.name").startsWith("Mac") && System.getProperty("os.arch") == "aarch64"

    private fun spare() = Files.createTempDirectory("p2p-spare").toFile()

    @Test
    fun aDevelopmentBinaryIsCheckedOnlyWhenItsHashIsGiven() {
        val f = File.createTempFile("cavchat-p2p", "").apply { writeText("#!/bin/sh\n") }
        val located = BundledP2p.locate(env = { if (it == "CAVCHAT_P2P_BIN") f.path else null }, property = { null }, spare = ::spare)
        assertEquals(f.absoluteFile, located?.file)
        assertNull(located?.sha256)
        val pinned = BundledP2p.locate(env = { mapOf("CAVCHAT_P2P_BIN" to f.path, "CAVCHAT_P2P_SHA256" to "AB")[it] }, property = { null }, spare = ::spare)
        assertEquals("ab", pinned?.sha256)
        // a factory whose file does not match its hash opens nothing
        val factory = BundledP2p.factory(env = { mapOf("CAVCHAT_P2P_BIN" to f.path, "CAVCHAT_P2P_SHA256" to "00")[it] }, property = { null }, spare = ::spare)
        assertNull(factory.open())
        assertNull(BundledP2p.locate(env = { if (it == "CAVCHAT_P2P_BIN") "/nonexistent/cavchat-p2p" else null }, property = { null }, spare = ::spare))
    }

    @Test
    fun theSidecarGetsAnAlmostEmptyEnvironment() {
        val env = mapOf("SystemRoot" to "C:\\Windows", "HOME" to "/Users/x", "CAVCHAT_DATA_DIR" to "/tmp/x", "TEMP" to "C:\\Temp")
        assertEquals(mapOf("SystemRoot" to "C:\\Windows", "TEMP" to "C:\\Temp"), BundledP2p.minimalEnvironment(env::get, "Windows 11"))
        assertEquals(emptyMap(), BundledP2p.minimalEnvironment(env::get, "Mac OS X"))
    }

    @Test
    fun theRealSidecarStartsKeepsItsKeyAndStops() = runBlocking {
        if (!available) return@runBlocking
        val factory = BundledP2p.factory(env = { mapOf("CAVCHAT_P2P_BIN" to dist.path, "CAVCHAT_P2P_SHA256" to BundledP2p.sha256(dist))[it] }, property = { null }, spare = ::spare)
        val store = MemoryStore()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
        try {
            val engine = P2pEngine(factory, store, scope)
            val id = assertNotNull(engine.start(emptyList()))
            assertTrue(Regex("^[0-9a-f]{64}$").matches(id), id)
            assertNotNull(store.value, "the key the engine made is kept")
            assertEquals("client", Json.parseToJsonElement(engine.call("status").toString()).jsonObject["role"]?.let { (it as JsonPrimitive).content })

            // a write to no stream, and a dial with no usable hint, answer as the API says
            val e = assertFailsWith<P2pException> { engine.dialPath("a".repeat(64), null, listOf("127.0.0.1:9"), 1_000) }
            assertTrue(e.code in setOf("UNREACHABLE", "TIMEOUT", "INVALID_ARGS"), e.code)

            // stopped and started again with the kept key: the same identity
            engine.stop(forgetKey = false)
            assertEquals(id, engine.start(emptyList()))
            engine.stop(forgetKey = true)
            assertNull(store.value)
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    @Test
    fun writesToNoStreamAreRefusedByTheRealSidecar() = runBlocking {
        if (!available) return@runBlocking
        val backend = BundledP2p.factory(env = { if (it == "CAVCHAT_P2P_BIN") dist.path else null }, property = { null }, spare = ::spare).open()!!
        try {
            backend.request("start", """{"role":"client","no_relays":true}""")
            assertEquals(P2pWire.WRITE_NO_STREAM, backend.write(99, byteArrayOf(1, 2, 3)))
        } finally {
            backend.close()
        }
    }
}
