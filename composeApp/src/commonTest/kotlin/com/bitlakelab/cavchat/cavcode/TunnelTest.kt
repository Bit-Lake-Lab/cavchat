package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.api.Message
import com.bitlakelab.cavchat.cavcode.api.ModelRef
import com.bitlakelab.cavchat.cavcode.remote.Fragments
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import com.bitlakelab.cavchat.cavcode.remote.TunnelMessage
import com.bitlakelab.cavchat.cavcode.remote.upgradeStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TunnelTest {
    @Test
    fun requestsAndResponsesRoundTrip() {
        val req = TunnelMessage.Req(
            7, "GET", "/api/agent",
            Tunnel.query("location[directory]" to "/Users/ana/code/app", "types" to listOf("a", "b")),
        )
        val text = Tunnel.encode(req)
        val o = Tunnel.json.parseToJsonElement(text).jsonObject
        assertEquals("req", (o["t"] as JsonPrimitive).content)
        assertEquals(JsonNull, o["body"])
        val q = o["query"]!!.jsonObject
        assertEquals("/Users/ana/code/app", (q["location[directory]"] as JsonPrimitive).content)
        assertEquals(2, (q["types"] as JsonArray).size)
        assertEquals(req, Tunnel.decode(text))

        val res = Tunnel.decode("""{"t":"res","id":7,"status":200,"body":{"data":[]},"extra":1}""")
        assertIs<TunnelMessage.Res>(res)
        assertEquals(200, res.status)
        assertEquals(TunnelMessage.End(3, "closed"), Tunnel.decode("""{"t":"end","id":3,"reason":"closed"}"""))
        assertNull(Tunnel.decode("""{"t":"future-kind","id":1}"""), "an unknown kind is ignored")
        val sub = Tunnel.decode(Tunnel.encode(TunnelMessage.Sub(2, "/api/event")))
        assertEquals(TunnelMessage.Sub(2, "/api/event"), sub)
    }

    @Test
    fun aSmallMessageIsNotSplit() {
        val text = Tunnel.encode(TunnelMessage.Res(1, 200, buildJsonObject { put("x", "y".repeat(1000)) }))
        assertEquals(listOf(text), Fragments.split(text))
    }

    @Test
    fun aLongMessageGoesAsFragmentsOnCodePoints() {
        // ASCII, two- and three-byte characters, astral (surrogate pairs) and characters JSON escapes
        val unit = "abc ñandú 漢字 🦎🚀 \"quote\" \\ \n\t"
        val big = Tunnel.encode(TunnelMessage.Res(9, 200, buildJsonObject { put("data", unit.repeat(40_000)) }))
        assertTrue(Fragments.utf8Size(big) > 3 * Fragments.MAX_BYTES)
        val parts = Fragments.split(big)
        assertTrue(parts.size >= 4, "${parts.size} fragments")
        val r = Fragments.Reassembler()
        var whole: String? = null
        parts.forEachIndexed { i, part ->
            assertTrue(Fragments.utf8Size(part) <= Fragments.MAX_BYTES + 64, "fragment $i is ${Fragments.utf8Size(part)} bytes")
            val frag = Tunnel.decode(part)
            assertIs<TunnelMessage.Frag>(frag)
            assertEquals(i < parts.lastIndex, frag.more)
            // never cut inside a surrogate pair
            assertTrue(!frag.data.first().isLowSurrogate() && !frag.data.last().isHighSurrogate(), "fragment $i cut a pair")
            whole = r.accept(frag)
            if (i < parts.lastIndex) assertNull(whole)
        }
        assertEquals(big, whole)
        assertEquals(Tunnel.decode(big), Tunnel.decode(whole!!))
    }

    @Test
    fun aLongRequestStartsWithItsKindAndId() {
        // the host reads `t` and `id` from the first fragment to answer 413 for a message too large
        val big = Tunnel.encode(TunnelMessage.Req(12, "POST", "/api/session/ses_1/prompt", body = buildJsonObject { put("text", "x".repeat(2 * Fragments.MAX_BYTES)) }))
        val first = Tunnel.decode(Fragments.split(big).first())
        assertIs<TunnelMessage.Frag>(first)
        assertTrue(first.data.startsWith("""{"t":"req","id":12,"""), first.data.take(40))
    }

    @Test
    fun aModelAlwaysCarriesItsProvider() {
        val o = Tunnel.json.encodeToJsonElement(ModelRef.serializer(), ModelRef("qwen3-coder-30b")).jsonObject
        assertEquals("cavs", (o["providerID"] as JsonPrimitive).content)
        assertEquals(null, o["variant"], "nulls stay out")
    }

    @Test
    fun aShellExitReadsWhateverComes() {
        fun exit(raw: String) = Tunnel.json.decodeFromString(Message.serializer(), """{"id":"msg_1","type":"shell","command":"ls","status":"exited","exit":$raw}""")
        assertEquals("0", exit("0").exitLabel)
        assertEquals(0.0, exit("0").exitCode)
        assertEquals("2", exit("2.0").exitLabel)
        assertEquals("1.5", exit("1.5").exitLabel)
        assertEquals("Infinity", exit("\"Infinity\"").exitLabel)
        assertEquals(Double.POSITIVE_INFINITY, exit("\"Infinity\"").exitCode)
        assertEquals(null, exit("null").exitLabel)
        assertEquals("signal", exit("\"signal\"").exitLabel)
        assertEquals(null, exit("\"signal\"").exitCode)
    }

    @Test
    fun aRefusedUpgradeReadsOnlyItsStatus() {
        assertEquals(404, upgradeStatus("Expected HTTP 101 response but was '404 Not Found'"))
        assertEquals(401, upgradeStatus("Handshake exception, expected status code 101 but was 401"))
        assertEquals(503, upgradeStatus("Unexpected response: HTTP/1.1 503 Service Unavailable"))
        assertEquals(null, upgradeStatus("Failed to connect to cavchat-api.bitlakelab.com:443"))
        assertEquals(null, upgradeStatus("wss://cavchat-api.bitlakelab.com:443/v1/remote/hosts/rh_1/connect: timeout"))
        assertEquals(null, upgradeStatus("Expected HTTP 101 response but was '200 OK'"))
        assertEquals(null, upgradeStatus(null))
    }

    @Test
    fun utf8SizeCountsLikeTheWire() {
        assertEquals(1, Fragments.utf8Size("a"))
        assertEquals(2, Fragments.utf8Size("ñ"))
        assertEquals(3, Fragments.utf8Size("漢"))
        assertEquals(4, Fragments.utf8Size("🦎"))
        assertEquals("abc ñandú 漢字 🦎".encodeToByteArray().size, Fragments.utf8Size("abc ñandú 漢字 🦎"))
    }
}
