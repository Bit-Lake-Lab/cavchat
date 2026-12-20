package com.bitlakelab.cavchat.cavcode.remote

import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.availableForRead
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * `cavcode-path/1` against the contract's vectors (DIRECT.md §3.3–§3.4, §3.8), on the platform's
 * own cryptography: path keys, preambles, frames both ways, the frames a reader must refuse, and
 * the resume proof.
 */
class PathCryptoVectorsTest {
    private val v = Json.parseToJsonElement(DIRECT_VECTORS_JSON).jsonObject
    private fun JsonObject.s(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.hex(key: String) = s(key).hexBytes()
    private fun list(key: String) = v.getValue(key).jsonArray.map { it.jsonObject }

    @Test
    fun pathKeys() = runTest {
        for (p in list("path_keys")) {
            val kind = PathKind.of(p.s("kind"))!!
            assertEquals("cavcode-path/1 ${kind.wire}", p.s("info"))
            assertContentEquals(p.hex("offer_hex"), B64Url.decode(p.s("offer")))
            assertContentEquals(p.hex("secret_hex"), B64Url.decode(p.s("secret")))
            val keys = PathCrypto.keys(SecretBytes(p.hex("secret_hex")), SecretBytes(p.hex("offer_hex")), p.hex("conn_hex"), kind)
            assertEquals(p.s("frame_c2h_hex"), keys.frameC2h.toHex(), kind.wire)
            assertEquals(p.s("frame_h2c_hex"), keys.frameH2c.toHex(), kind.wire)
            assertEquals(p.s("k_hex"), keys.frameC2h.toHex() + keys.frameH2c.toHex())
        }
    }

    @Test
    fun preambles() {
        val pre = v.getValue("preambles").jsonObject
        for ((name, kind) in listOf("lan" to PathKind.Lan, "iroh" to PathKind.Iroh)) {
            val p = pre.getValue(name).jsonObject
            assertEquals(p.getValue("type").jsonPrimitive.int, kind.preambleType.toInt())
            assertEquals(p.s("hex"), PathCrypto.preamble(kind, SecretBytes(p.hex("offer_hex")), p.hex("conn_hex")).toHex())
        }
    }

    @Test
    fun framesBothWays() = runTest {
        // per key, in counter order: sealing gives the wire bytes, reading them gives the plaintext
        for ((key, frames) in list("frames").groupBy { it.s("key_hex") }) {
            val sender = FrameCipher(key.hexBytes(), ByteArray(32))
            val out = ByteChannel()
            val writer = FrameChannel(stream(ByteReadChannel(ByteArray(0)), out), sender)
            var wire = ByteArray(0)
            for (f in frames.sortedBy { it.getValue("counter").jsonPrimitive.int }) {
                assertEquals(f.s("nonce_hex"), FrameCipher.nonce(f.getValue("counter").jsonPrimitive.int.toLong()).toHex())
                writer.write(f.s("plaintext"))
                val written = ByteArray(out.availableForRead).also { out.readFully(it) }
                assertEquals(f.s("wire_hex"), written.toHex(), "${f.s("kind")} ${f.s("direction")} ${f.s("counter")}")
                wire += written
            }
            val reader = FrameChannel(stream(ByteReadChannel(wire), ByteChannel()), FrameCipher(ByteArray(32), key.hexBytes()))
            for (f in frames) {
                val frame = reader.read()
                assertEquals(Tunnel.decode(f.s("plaintext")), frame.message)
            }
        }
    }

    @Test
    fun framesToRefuse() = runTest {
        val valid = list("frames").groupBy { it.s("key_hex") }
        for (r in list("rejected_frames")) {
            // the frames before this one (its counter) read fine, then this one is refused
            val before = valid.getValue(r.s("key_hex")).sortedBy { it.getValue("counter").jsonPrimitive.int }
                .take(r.getValue("counter").jsonPrimitive.int)
            val wire = before.fold(ByteArray(0)) { acc, f -> acc + f.hex("wire_hex") } + r.hex("wire_hex")
            val reader = FrameChannel(stream(ByteReadChannel(wire), ByteChannel()), FrameCipher(ByteArray(32), r.hex("key_hex")))
            repeat(before.size) { reader.read() }
            assertFailsWith<PathProtocolException>(r.s("reason")) { reader.read() }
        }
    }

    @Test
    fun resumeProof() = runTest {
        val r = v.getValue("resume").jsonObject
        val offer = SecretBytes(r.hex("offer_hex"))
        val key = PathCrypto.resumeKey(SecretBytes(r.hex("secret_hex")), offer)
        assertEquals(r.s("resume_key_hex"), key.bytes().toHex())
        assertEquals("cavcode-path/1 resume ${r.s("channel")}", r.s("message"))
        val proof = PathCrypto.resumeProof(key, r.s("channel"))
        assertEquals(r.s("proof_hex"), proof.toHex())
        assertEquals(r.s("proof"), B64Url.encode(proof))
        assertEquals(r.s("path_resume"), Tunnel.encode(PathMessage.Resume(offer, proof)))
        assertEquals(PathMessage.Resume(offer, proof), Tunnel.decode(r.s("path_resume")))
    }

    private fun stream(input: ByteReadChannel, output: ByteChannel) = object : DuplexStream {
        override val input = input
        override val output = output
        override fun close() = Unit
    }

    private suspend fun ByteChannel.readFully(into: ByteArray) {
        var at = 0
        while (at < into.size) at += readAvailable(into, at, into.size - at)
    }

    private fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
