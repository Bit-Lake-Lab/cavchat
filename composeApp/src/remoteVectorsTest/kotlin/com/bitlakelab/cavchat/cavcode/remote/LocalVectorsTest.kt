package com.bitlakelab.cavchat.cavcode.remote

import com.bitlakelab.cavchat.cavcode.local.CertificatePayload
import com.bitlakelab.cavchat.cavcode.local.PrivateAddresses
import com.bitlakelab.cavchat.cavcode.local.TrustAnchors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The parts of local sessions (DIRECT.md §5) the app does itself, against the contract's vectors:
 * which addresses are private, reading a certificate's payload, and the test authority it pins in
 * development builds. The engine checks signatures, binds and discovery records.
 */
class LocalVectorsTest {
    private val v = Json.parseToJsonElement(DIRECT_VECTORS_JSON).jsonObject
    private fun JsonObject.s(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun privateAddresses() {
        for (a in v.getValue("private_addresses").jsonArray.map { it.jsonObject }) {
            assertEquals(a.getValue("private").jsonPrimitive.boolean, PrivateAddresses.isPrivate(a.s("addr")), a.s("addr"))
        }
    }

    @Test
    fun certificatePayloads() {
        val section = v.getValue("certificates").jsonObject
        for (c in section.getValue("certificates").jsonArray.map { it.jsonObject }) {
            val payload = assertNotNull(CertificatePayload.of(c.s("certificate")), c.s("role"))
            val expected = Json.parseToJsonElement(c.s("payload_json")).jsonObject
            assertEquals(expected.s("acct"), payload.acct)
            assertEquals(expected.s("dev"), payload.dev)
            assertEquals(expected.s("sid"), payload.sid)
            assertEquals(c.s("role"), payload.role)
            assertEquals(expected.s("exp").toLong(), payload.exp)
        }
    }

    @Test
    fun theTestAuthorityIsTheVectorsOne() {
        val authority = v.getValue("certificates").jsonObject.getValue("authority").jsonObject
        assertEquals(authority.s("kid"), TrustAnchors.TEST.kid)
        assertEquals(authority.s("public_key"), TrustAnchors.TEST.publicKey)
    }
}
