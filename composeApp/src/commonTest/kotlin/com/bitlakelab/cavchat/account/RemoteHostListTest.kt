package com.bitlakelab.cavchat.account

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** `GET /v1/remote/hosts` as the app reads it. */
class RemoteHostListTest {
    @Test
    fun aComputerWithNullFieldsIsStillListed() = runTest {
        val body = """{"hosts":[
            {"id":"rh_2","name":"CavCode dev host","project":null,"device_id":"dev_host","device_name":null,
             "platform":null,"app_version":"0.2.3","connected_at":"2026-12-20T01:42:13.745Z","public_key":null},
            {"id":"rh_3","name":"MacBook","device_id":"dev_3","platform":"macos","connected_at":"2026-12-20T01:00:00Z","public_key":"AAAA"}
        ]}"""
        val http = HttpClient(MockEngine { respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json")) })
        val hosts = CloudApi(http, "https://api.test", "macos", "1.0.0").remoteHosts(CloudAuth("token", "ses_1"))
        assertEquals(listOf("rh_2", "rh_3"), hosts.map { it.id })
        assertEquals("", hosts[0].platform)
        assertEquals("", hosts[0].publicKey)
        assertEquals("dev_host", hosts[0].deviceId)
        assertEquals("macos", hosts[1].platform)
    }
}
