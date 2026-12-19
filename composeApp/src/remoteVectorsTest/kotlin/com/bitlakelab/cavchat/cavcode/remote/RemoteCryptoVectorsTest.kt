package com.bitlakelab.cavchat.cavcode.remote

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * `cavcode-remote/1` against the contract's vectors, on the platform's own cryptography: the
 * JDK's on the desktop, Android's (Conscrypt) as an instrumented test, CryptoKit on iOS.
 */
class RemoteCryptoVectorsTest {
    private val v = Json.parseToJsonElement(REMOTE_VECTORS_JSON).jsonObject
    private fun JsonObject.s(key: String) = getValue(key).jsonPrimitive.content
    private val host = v.getValue("host").jsonObject
    private val client = v.getValue("client").jsonObject

    private suspend fun keys(o: JsonObject) = RemoteCrypto.importPkcs8(Base64.decode(o.s("private_key_pkcs8_base64")))

    @Test
    fun keysSecretAndKeyMaterial() = runTest {
        val h = keys(host)
        val c = keys(client)
        assertEquals(host.s("public_key"), B64Url.encode(h.publicKey))
        assertEquals(client.s("public_key"), B64Url.encode(c.publicKey))
        assertEquals(65, h.publicKey.size)
        assertEquals(4, h.publicKey[0].toInt())

        val secret = RemoteCrypto.sharedSecret(c, h.publicKey)
        assertEquals(v.s("shared_secret_hex"), secret.toHex())
        assertEquals(v.s("shared_secret_hex"), RemoteCrypto.sharedSecret(h, c.publicKey).toHex())
        assertEquals(v.s("salt_hex"), (h.publicKey + c.publicKey).toHex())
        assertEquals("cavcode-remote/1", v.s("info"))

        val okm = RemoteCrypto.keyMaterial(secret, h.publicKey, c.publicKey)
        assertEquals(v.s("okm_hex"), okm.toHex())
        assertEquals(v.s("client_to_host_key_hex"), okm.copyOfRange(0, 32).toHex())
        assertEquals(v.s("host_to_client_key_hex"), okm.copyOfRange(32, 64).toHex())
    }

    @Test
    fun framesBothWays() = runTest {
        val h = keys(host)
        val c = keys(client)
        val clientSide = RemoteCrypto.clientCipher(c, h.publicKey)
        val hostSide = RemoteCrypto.hostCipher(h, c.publicKey)
        val frames = v.getValue("frames").jsonArray.map { it.jsonObject }
        for (f in frames) {
            assertEquals(f.s("nonce_hex"), FrameCipher.nonce(f.getValue("counter").jsonPrimitive.int.toLong()).toHex())
        }
        // in the vectors' order: client frame 0, 1, then host frame 0, 1
        for (f in frames) {
            val plain = f.s("plaintext").encodeToByteArray()
            val payload = f.s("payload")
            if (f.s("direction") == "client_to_host") {
                assertEquals(payload, B64Url.encode(clientSide.seal(plain)), "client frame ${f.s("counter")}")
                assertContentEquals(plain, hostSide.open(B64Url.decode(payload)))
            } else {
                assertEquals(payload, B64Url.encode(hostSide.seal(plain)), "host frame ${f.s("counter")}")
                assertContentEquals(plain, clientSide.open(B64Url.decode(payload)))
            }
        }
        assertTrue(frames.any { "ñandú" in it.s("plaintext") })
    }

    @Test
    fun aFrameOutOfOrderDoesNotOpen() = runTest {
        val h = keys(host)
        val c = keys(client)
        val hostSide = RemoteCrypto.hostCipher(h, c.publicKey)
        val second = v.getValue("frames").jsonArray.map { it.jsonObject }
            .first { it.s("direction") == "client_to_host" && it.s("counter") == "1" }
        assertFailsWith<Throwable> { hostSide.open(B64Url.decode(second.s("payload"))) }
    }

    @Test
    fun freshKeysAgree() = runTest {
        val h = RemoteCrypto.generateKeyPair()
        val c = RemoteCrypto.generateKeyPair()
        val clientSide = RemoteCrypto.clientCipher(c, h.publicKey)
        val hostSide = RemoteCrypto.hostCipher(h, c.publicKey)
        repeat(3) { i ->
            val text = "frame $i ✓".encodeToByteArray()
            assertContentEquals(text, hostSide.open(clientSide.seal(text)))
            assertContentEquals(text, clientSide.open(hostSide.seal(text)))
        }
        val fp = RemoteCrypto.fingerprint(h.publicKey)
        assertTrue(Regex("^[0-9a-f]{4}( [0-9a-f]{4}){3}$").matches(fp), fp)
        assertEquals(fp, RemoteCrypto.fingerprint(h.publicKey.copyOf()))
    }

    @Test
    fun theFingerprintIsTheFirstEightBytesOfSha256() = runTest {
        // SHA-256 of the vectors' host key, computed independently (Node: createHash('sha256'))
        val fp = RemoteCrypto.fingerprint(B64Url.decode(host.s("public_key")))
        assertEquals(FINGERPRINT_OF_VECTOR_HOST, fp)
    }
}

/** SHA-256 of the vectors' host public key, first 8 bytes, as computed by Node's crypto. */
internal const val FINGERPRINT_OF_VECTOR_HOST = "2c4d 4c4b c9b5 016b"
