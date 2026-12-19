package com.bitlakelab.cavchat.cavcode.remote

import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom

/**
 * `cavcode-path/1` keys (cavchat-cloud docs/DIRECT.md §3.3): every connection attempt derives
 * its own keys from the offer's secret, so parallel attempts never share a key and nonce.
 *
 * ```
 * k          = HKDF-SHA256(ikm = secret, salt = offer || conn, info = "cavcode-path/1 " || kind, L = 64)
 * frame_c2h  = k[0..32)     frame_h2c = k[32..64)
 * resume_key = HKDF-SHA256(ikm = secret, salt = offer, info = "cavcode-path/1 resume", L = 32)
 * proof      = HMAC-SHA256(resume_key, "cavcode-path/1 resume " || channel)
 * ```
 */
object PathCrypto {
    const val PROTOCOL = "cavcode-path/1"
    const val OFFER_SIZE = 16
    const val SECRET_SIZE = 32
    const val CONN_SIZE = 16

    /** The preambles' magic (§3.5, §4.3); a type byte per kind follows. */
    private val MAGIC = "CVP1".encodeToByteArray()
    const val PREAMBLE_SIZE = 37

    private val provider get() = remoteCryptoProvider

    /** 16 random bytes: a connection attempt's `conn`. */
    fun newConn(): ByteArray = CryptographyRandom.nextBytes(CONN_SIZE)

    /** The frame keys of connection attempt [conn] of an offer, for a [kind] connection. */
    suspend fun keys(secret: SecretBytes, offer: SecretBytes, conn: ByteArray, kind: PathKind): PathKeys {
        require(kind.direct) { "relay has no path keys" }
        require(secret.size == SECRET_SIZE && offer.size == OFFER_SIZE && conn.size == CONN_SIZE) { "bad offer or conn size" }
        val k = hkdf(secret.bytes(), salt = offer.bytes() + conn, info = "$PROTOCOL ${kind.wire}", size = 64)
        return PathKeys(k)
    }

    /** The key of an offer's resume proofs. */
    suspend fun resumeKey(secret: SecretBytes, offer: SecretBytes): SecretBytes =
        SecretBytes(hkdf(secret.bytes(), salt = offer.bytes(), info = "$PROTOCOL resume", size = 32))

    /** The proof that re-attaches a direct path to the new relay channel [channel]. */
    suspend fun resumeProof(resumeKey: SecretBytes, channel: String): ByteArray =
        provider.get(HMAC).keyDecoder(SHA256).decodeFromByteArray(HMAC.Key.Format.RAW, resumeKey.bytes())
            .signatureGenerator().generateSignature("$PROTOCOL resume $channel".encodeToByteArray())

    /**
     * What a client writes first on a direct connection: `"CVP1" || type || offer || conn` (37
     * bytes), type `0x01` on `lan` and `0x03` on an `iroh` stream.
     */
    fun preamble(kind: PathKind, offer: SecretBytes, conn: ByteArray): ByteArray {
        require(kind.direct && offer.size == OFFER_SIZE && conn.size == CONN_SIZE)
        return MAGIC + byteArrayOf(kind.preambleType) + offer.bytes() + conn
    }

    private suspend fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, size: Int): ByteArray =
        provider.get(HKDF).secretDerivation(SHA256, size.bytes, salt = salt, info = info.encodeToByteArray()).deriveSecretToByteArray(ikm)
}

/** One connection attempt's frame keys, one per direction. */
class PathKeys internal constructor(k: ByteArray) {
    init {
        require(k.size == 64)
    }

    internal val frameC2h: ByteArray = k.copyOfRange(0, 32)
    internal val frameH2c: ByteArray = k.copyOfRange(32, 64)

    /** The client's frame ciphers: it seals with `frame_c2h` and opens with `frame_h2c`. */
    fun clientFrames(): FrameCipher = FrameCipher(sendKey = frameC2h, receiveKey = frameH2c)

    /** The host's side of the same connection. */
    fun hostFrames(): FrameCipher = FrameCipher(sendKey = frameH2c, receiveKey = frameC2h)

    override fun toString(): String = "PathKeys(…)"
}
