package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.remote.B64Url
import com.bitlakelab.cavchat.cavcode.remote.DuplexStream
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.readInt
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writeInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * A certificate as the account API makes them (DIRECT.md §5.2), with a signature nobody checks:
 * the engine in tests is scripted.
 */
fun testCertificate(
    dev: String = "dev_phone",
    sid: String = "ses_phone",
    role: String = "client",
    acct: String = "acct_1",
    iat: Long = 1_766_100_000,
    exp: Long = iat + 7 * 24 * 3600,
): String {
    val payload = buildJsonObject {
        put("v", 1); put("kid", "test1"); put("acct", acct); put("dev", dev); put("sid", sid)
        put("role", role); put("key", "device-key"); put("iat", iat); put("exp", exp)
    }.toString()
    return B64Url.encode(payload.encodeToByteArray()) + "." + B64Url.encode(ByteArray(64))
}

/** A host's certificate fields as the engine reports them in `peer`. */
fun hostPeer(dev: String = "dev_1", role: String = "host", sid: String = "ses_host", acct: String = "acct_1"): JsonObject = buildJsonObject {
    put("acct", acct); put("dev", dev); put("sid", sid); put("role", role); put("exp", 1_766_704_800)
}

/**
 * CavCode's end of a local session (DIRECT.md §5.4) in memory: `length (u32 BE) || JSON` on the
 * stream, its `path.info` first, the client's expected first, then the tunnel of [direct]'s host
 * as on a relay channel. [sendInfo] false plays a host that never says who it is.
 */
class FakeLocalHost(private val direct: FakeDirectHost) {
    /** The client's `path.info`, as received. */
    val infos = mutableListOf<JsonObject>()
    var sendInfo = true
    var pings = 0

    suspend fun serve(stream: DuplexStream, channelId: String) {
        val lock = Mutex()
        suspend fun write(text: String) = lock.withLock {
            val bytes = text.encodeToByteArray()
            stream.output.writeInt(bytes.size)
            stream.output.writeByteArray(bytes)
            stream.output.flush()
        }
        suspend fun read(): String = stream.input.readByteArray(stream.input.readInt()).decodeToString()
        try {
            if (sendInfo) {
                write(
                    buildJsonObject {
                        put("t", "path.info"); put("v", 1); put("name", "MacBook"); put("project", "/work/app")
                        put("app_version", "0.2.4"); put("device_id", "dev_1")
                    }.toString(),
                )
            }
            infos += Tunnel.json.parseToJsonElement(read()).jsonObject
            val endpoint = direct.channel(channelId) { part -> write(part) }
            try {
                while (true) {
                    val text = read()
                    if (text.contains("\"path.ping\"")) {
                        pings++
                        write("""{"t":"path.pong","v":1}""")
                    } else {
                        endpoint.receive(text)
                    }
                }
            } finally {
                endpoint.closed()
            }
        } catch (_: Exception) {
            stream.close()
        }
    }
}
