package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.remote.Fragments
import com.bitlakelab.cavchat.cavcode.remote.Tunnel
import com.bitlakelab.cavchat.cavcode.remote.TunnelMessage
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
    fun utf8SizeCountsLikeTheWire() {
        assertEquals(1, Fragments.utf8Size("a"))
        assertEquals(2, Fragments.utf8Size("ñ"))
        assertEquals(3, Fragments.utf8Size("漢"))
        assertEquals(4, Fragments.utf8Size("🦎"))
        assertEquals("abc ñandú 漢字 🦎".encodeToByteArray().size, Fragments.utf8Size("abc ñandú 漢字 🦎"))
    }
}
