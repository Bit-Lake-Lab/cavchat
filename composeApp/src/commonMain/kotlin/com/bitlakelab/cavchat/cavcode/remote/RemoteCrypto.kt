package com.bitlakelab.cavchat.cavcode.remote

import dev.whyoleg.cryptography.BinarySize.Companion.bits
import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.io.encoding.Base64

/** The platform's cryptography: the JDK's on Android and the desktop, CryptoKit on iOS. */
internal expect val remoteCryptoProvider: CryptographyProvider

/**
 * `cavcode-remote/1` (cavchat-cloud docs/CAVCODE.md §4): ECDH P-256 between the host's key and
 * the client's, HKDF-SHA256 over the 32-byte x-coordinate (salt = host key || client key, info =
 * the protocol name, 64 bytes: client→host key, then host→client key), AES-256-GCM without
 * additional data under counter nonces.
 */
object RemoteCrypto {
    const val PROTOCOL = "cavcode-remote/1"

    private val provider get() = remoteCryptoProvider

    /** A fresh P-256 key pair, one per connection. */
    suspend fun generateKeyPair(): RemoteKeyPair {
        val pair = provider.get(ECDH).keyPairGenerator(EC.Curve.P256).generateKey()
        return RemoteKeyPair(pair.privateKey, pair.publicKey.encodeToByteArray(EC.PublicKey.Format.RAW))
    }

    /** A key pair from a PKCS#8 private key (tests, and a host that keeps its key). */
    suspend fun importPkcs8(der: ByteArray): RemoteKeyPair {
        val private = provider.get(ECDH).privateKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PrivateKey.Format.DER, der)
        return RemoteKeyPair(private, private.getPublicKey().encodeToByteArray(EC.PublicKey.Format.RAW))
    }

    /** The ECDH secret: the shared point's 32-byte x-coordinate. */
    suspend fun sharedSecret(own: RemoteKeyPair, peerPublicKey: ByteArray): ByteArray {
        val peer = provider.get(ECDH).publicKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PublicKey.Format.RAW, peerPublicKey)
        return own.privateKey.sharedSecretGenerator().generateSharedSecretToByteArray(peer)
    }

    /** HKDF-SHA256(secret, salt = host key || client key, info = [PROTOCOL]), 64 bytes. */
    suspend fun keyMaterial(secret: ByteArray, hostPublicKey: ByteArray, clientPublicKey: ByteArray): ByteArray =
        provider.get(HKDF)
            .secretDerivation(SHA256, 64.bytes, salt = hostPublicKey + clientPublicKey, info = PROTOCOL.encodeToByteArray())
            .deriveSecretToByteArray(secret)

    /** The client's two ciphers for a channel to the host whose public key is [hostPublicKey]. */
    suspend fun clientCipher(own: RemoteKeyPair, hostPublicKey: ByteArray): FrameCipher {
        val okm = keyMaterial(sharedSecret(own, hostPublicKey), hostPublicKey, own.publicKey)
        return FrameCipher(sendKey = okm.copyOfRange(0, 32), receiveKey = okm.copyOfRange(32, 64))
    }

    /** The host's side of the same channel ([clientPublicKey] is in the relay's `open`). */
    suspend fun hostCipher(own: RemoteKeyPair, clientPublicKey: ByteArray): FrameCipher {
        val okm = keyMaterial(sharedSecret(own, clientPublicKey), own.publicKey, clientPublicKey)
        return FrameCipher(sendKey = okm.copyOfRange(32, 64), receiveKey = okm.copyOfRange(0, 32))
    }

    /**
     * What the user compares with the one CavCode prints: the first 8 bytes of SHA-256 of the
     * 65-byte public key, as four groups of four hex digits ("3f2a 9c01 7b44 e2d0").
     */
    suspend fun fingerprint(publicKey: ByteArray): String =
        provider.get(SHA256).hasher().hash(publicKey).copyOfRange(0, 8).toHex().chunked(4).joinToString(" ")

    internal suspend fun aesKey(raw: ByteArray): AES.GCM.Key =
        provider.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, raw)

    internal val TAG = 128.bits
}

/** A P-256 key pair; [publicKey] is the 65-byte uncompressed point. */
class RemoteKeyPair internal constructor(internal val privateKey: ECDH.PrivateKey, val publicKey: ByteArray)

/**
 * One direction's AES-256-GCM per side of a channel. The nonce is 4 zero bytes and the frame's
 * 8-byte big-endian counter; each direction counts from 0 and the counters are never sent, so a
 * lost, repeated or reordered frame does not open and ends the channel. (Explicit nonces are
 * what the library calls delicate: here each key is used once per counter value, by design.)
 * The relay channel and every direct connection have their own (§3.4 of DIRECT.md).
 */
@OptIn(DelicateCryptographyApi::class)
class FrameCipher(sendKey: ByteArray, receiveKey: ByteArray) {
    private val sendKey = sendKey.copyOf()
    private val receiveKey = receiveKey.copyOf()
    private val lock = Mutex()
    private var sent = 0L
    private var received = 0L
    private var sealer: AES.GCM.Key? = null
    private var opener: AES.GCM.Key? = null

    /** Encrypts the next outgoing frame: ciphertext || 16-byte tag. */
    suspend fun seal(plaintext: ByteArray): ByteArray = lock.withLock {
        val key = sealer ?: RemoteCrypto.aesKey(sendKey).also { sealer = it }
        val out = key.cipher(RemoteCrypto.TAG).encryptWithIv(nonce(sent), plaintext, null)
        sent++
        out
    }

    /** Decrypts the next incoming frame; throws when it does not open with the expected counter. */
    suspend fun open(payload: ByteArray): ByteArray = lock.withLock {
        val key = opener ?: RemoteCrypto.aesKey(receiveKey).also { opener = it }
        val out = key.cipher(RemoteCrypto.TAG).decryptWithIv(nonce(received), payload, null)
        received++
        out
    }

    companion object {
        fun nonce(counter: Long): ByteArray = ByteArray(12).also { b ->
            for (i in 0 until 8) b[4 + i] = (counter ushr (56 - 8 * i)).toByte()
        }
    }
}

/** Unpadded base64url, the relay's encoding of keys and payloads. */
object B64Url {
    private val codec = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
    private val encoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    fun encode(bytes: ByteArray): String = encoder.encode(bytes)
    fun decode(text: String): ByteArray = codec.decode(text)
}

internal fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

internal fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
