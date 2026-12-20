package com.bitlakelab.cavchat.p2p

import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.writeByteArray
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The app's engine client against a scripted engine: its lifecycle, the device key, streams and events. */
class P2pEngineTest {
    private class Rig(val engine: P2pEngine, val store: MemoryStore, val backends: MutableList<FakeEngineBackend>) {
        val backend get() = backends.last()
    }

    private fun TestScope.rig(store: MemoryStore = MemoryStore(), noEngine: Boolean = false, setup: FakeEngineBackend.() -> Unit = {}): Rig {
        val backends = mutableListOf<FakeEngineBackend>()
        val factory = P2pBackendFactory {
            if (noEngine) null else FakeEngineBackend(backgroundScope).apply(setup).also(backends::add)
        }
        val engine = P2pEngine(factory, store, backgroundScope, StandardTestDispatcher(testScheduler))
        return Rig(engine, store, backends)
    }

    private suspend fun until(check: () -> Boolean) = withTimeout(10.seconds) { while (!check()) delay(5) }

    @Test
    fun theKeyTheEngineMakesIsKeptAndUsedAgain() = runTest {
        val r = rig()
        assertEquals("c".repeat(64), r.engine.start(listOf("https://relay.example.com")))
        val first = r.backend.calls("start").single()
        assertNull(first["secret_key"], "no key yet: the engine makes one")
        assertEquals("client", first["role"]!!.jsonPrimitive.content)
        assertEquals(listOf("https://relay.example.com"), first["relays"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(r.backend.madeKey, r.store.value)

        // running already: the same engine, whatever relays a later channel names
        assertEquals("c".repeat(64), r.engine.start(listOf("https://other.example.com")))
        assertEquals(1, r.backends.size)

        r.engine.stop(forgetKey = false)
        assertTrue(r.backends.single().closed)
        r.engine.start()
        assertEquals(r.store.value, r.backend.calls("start").single()["secret_key"]!!.jsonPrimitive.content)
    }

    @Test
    fun aKeyTheEngineRefusesIsReplaced() = runTest {
        val r = rig(MemoryStore("broken")) { refusedKeys = setOf("broken") }
        assertEquals("c".repeat(64), r.engine.start())
        assertEquals(1, r.store.clears)
        assertEquals(r.backend.madeKey, r.store.value)
    }

    @Test
    fun aKeyStoreThatFailsLeavesTheEngineRunning() = runTest {
        // a Keychain without its entitlement, for one
        val broken = object : com.bitlakelab.cavchat.account.SecureStore {
            override fun read(): String? = error("Keychain refused the account")
            override fun write(value: String) = error("Keychain refused the account")
            override fun clear() = error("Keychain refused the account")
        }
        val factory = P2pBackendFactory { FakeEngineBackend(backgroundScope) }
        val engine = P2pEngine(factory, broken, backgroundScope, StandardTestDispatcher(testScheduler))
        assertEquals("c".repeat(64), engine.start())
        engine.stop(forgetKey = true)
        assertFalse(engine.isRunning)
    }

    @Test
    fun signingOutForgetsTheKey() = runTest {
        val r = rig()
        r.engine.start()
        r.engine.stop(forgetKey = true)
        assertNull(r.store.value)
        assertFalse(r.engine.isRunning)
        assertEquals(1, r.backend.calls("shutdown").size)
        assertTrue(r.backend.closed)
    }

    @Test
    fun aBuildWithoutTheEngineHasNone() = runTest {
        val r = rig(noEngine = true)
        assertNull(r.engine.start())
        assertFalse(r.engine.isRunning)
        assertFailsWith<P2pException> { r.engine.call("status") }
    }

    @Test
    fun aDialedStreamCarriesBytesBothWaysAndFollowsItsRoute() = runTest {
        val fromHost = CompletableDeferred<ByteArray>()
        val r = rig {
            onDial = { _ ->
                FakeEngineBackend.Answer(EngineRoute("relay", null)) { host ->
                    host.output.writeByteArray("hello".encodeToByteArray())
                    host.output.flush()
                    fromHost.complete(host.input.readByteArray(5))
                }
            }
        }
        r.engine.start()
        val s = r.engine.dialPath("d".repeat(64), "https://relay.example.com", listOf("192.168.0.62:51820"), 10_000)
        val dial = r.backend.calls("dial_path").single()
        assertEquals("d".repeat(64), dial["endpoint_id"]!!.jsonPrimitive.content)
        assertEquals("https://relay.example.com", dial["relay_url"]!!.jsonPrimitive.content)
        assertEquals("path", s.alpn)
        assertFalse(s.route.value.direct)

        assertContentEquals("hello".encodeToByteArray(), s.input.readByteArray(5))
        s.output.writeByteArray("world".encodeToByteArray())
        s.output.flush()
        assertContentEquals("world".encodeToByteArray(), withTimeout(5.seconds) { fromHost.await() })

        r.backend.streams.getValue(s.id).route("direct", "public")
        assertEquals(EngineRoute("direct", "public", 3), withTimeout(5.seconds) { s.route.first { it.direct } })
        assertFalse(s.route.value.private)

        // the host closes: the stream ends with its code
        r.backend.streams.getValue(s.id).closeFromHost(1)
        assertEquals(StreamEnd("peer_closed", 1), withTimeout(5.seconds) { s.ended.await() })
    }

    @Test
    fun closingAStreamClosesItInTheEngine() = runTest {
        val r = rig { onDial = { FakeEngineBackend.Answer { } } }
        r.engine.start()
        val s = r.engine.dialPath("d".repeat(64), null, listOf("192.168.0.62:51820"), 10_000)
        s.close()
        until { r.backend.calls("close").isNotEmpty() }
        assertEquals(s.id, (r.backend.calls("close").single()["stream_id"] as JsonPrimitive).content.toLong())
    }

    @Test
    fun aStreamOpenedForACancelledDialIsClosed() = runTest {
        val r = rig {
            onDial = { FakeEngineBackend.Answer { } }
            holdDialReply = CompletableDeferred()
        }
        r.engine.start()
        val dial = async { r.engine.dialPath("d".repeat(64), null, listOf("192.168.0.62:51820"), 10_000) }
        until { r.backend.streams.isNotEmpty() }
        delay(100)
        dial.cancel()
        until { r.backend.streams.values.single().closedWith != null }
    }

    @Test
    fun anEngineThatDiesLosesItsStreamsAndTheNextStartOpensAnother() = runTest {
        val r = rig { onDial = { FakeEngineBackend.Answer { } } }
        r.engine.start()
        val s = r.engine.dialPath("d".repeat(64), null, listOf("192.168.0.62:51820"), 10_000)
        r.backend.die()
        assertEquals("lost", withTimeout(5.seconds) { s.ended.await() }.reason)
        until { !r.engine.isRunning }
        assertEquals("c".repeat(64), r.engine.start())
        assertEquals(2, r.backends.size)
        assertEquals(r.store.value, r.backend.calls("start").single()["secret_key"]!!.jsonPrimitive.content)
    }

    @Test
    fun aDialThatFailsSaysWhy() = runTest {
        val r = rig { onDial = { null } }
        r.engine.start()
        val e = assertFailsWith<P2pException> { r.engine.dialPath("d".repeat(64), null, listOf("192.168.0.62:51820"), 10_000) }
        assertEquals("UNREACHABLE", e.code)
    }

    @Test
    fun framedEventsSplitIntoJsonAndBytes() {
        val json = """{"type":"stream_data","stream_id":1}""".encodeToByteArray()
        val frame = byteArrayOf(0, 0, 0, json.size.toByte()) + json + byteArrayOf(1, 2, 3)
        val e = P2pWire.decodeFramedEvent(frame)
        assertEquals("""{"type":"stream_data","stream_id":1}""", e.json)
        assertContentEquals(byteArrayOf(1, 2, 3), e.bytes)
        assertNull(P2pWire.decodeFramedEvent(byteArrayOf(0, 0, 0, 2) + "{}".encodeToByteArray()).bytes)
        assertFailsWith<IllegalArgumentException> { P2pWire.decodeFramedEvent(byteArrayOf(0, 0, 1, 0, 1)) }
    }
}
