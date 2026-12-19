package com.bitlakelab.cavchat.support

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ReportDetailsTest {
    private val pixel = DeviceFacts("android", "Android 15", "Google Pixel 9", 12L * (1L shl 30))
    private val app = AppFacts("cavs-mesh 0.6.0", "gemma-4-e2b-it", "gpu", "Mali-G715", signedIn = true, cavcodeComputers = 2)

    @Test
    fun theUserAgentNamesTheAppThePlatformItsVersionAndTheDevice() {
        assertEquals("CavChat/0.1.0 (android 15; Google Pixel 9)", ReportDetailsBuilder.userAgent("CavChat", "0.1.0", pixel))
        assertEquals(
            "CavChat/0.1.0 (macos 26.2; Mac16,7)",
            ReportDetailsBuilder.userAgent("CavChat", "0.1.0", DeviceFacts("macos", "macOS 26.2", "Mac16,7", 0)),
        )
        assertEquals(
            "CavChat/0.1.0 (windows 11 (10.0))",
            ReportDetailsBuilder.userAgent("CavChat", "0.1.0", DeviceFacts("windows", "Windows 11 (10.0)", null, 0)),
        )
        assertEquals("CavChat/0.1.0 (linux)", ReportDetailsBuilder.userAgent("CavChat", "0.1.0", DeviceFacts("linux", null, "", 0)))
    }

    @Test
    fun theMetadataHasEveryFactUnderItsKey() {
        val d = ReportDetailsBuilder.build("CavChat", "0.1.0", pixel, app, "es-ES", "chat")
        assertEquals("0.1.0", d.appVersion)
        assertEquals(
            mapOf(
                "app_version" to "0.1.0", "platform" to "android", "os_version" to "Android 15", "device" to "Google Pixel 9",
                "locale" to "es-ES", "runtime" to "cavs-mesh 0.6.0", "model" to "gemma-4-e2b-it", "backend" to "gpu",
                "gpu" to "Mali-G715", "memory_gb" to "12", "signed_in" to "true", "screen" to "chat", "cavcode_computers" to "2",
            ),
            d.metadata,
        )
        // in the order the person reads them
        assertEquals("app_version", d.metadata.keys.first())
    }

    @Test
    fun whatIsNotKnownIsLeftOut() {
        val bare = AppFacts(runtime = null, model = null, backend = null, gpu = null, signedIn = false, cavcodeComputers = 0)
        val d = ReportDetailsBuilder.build("CavChat", "0.1.0", DeviceFacts("ios", null, null, 0), bare, "en-US", "settings")
        assertEquals(
            setOf("app_version", "platform", "locale", "signed_in", "screen", "cavcode_computers"),
            d.metadata.keys,
        )
        assertEquals("false", d.metadata["signed_in"])
        assertFalse("model" in d.metadata)
    }

    @Test
    fun memoryReadsInGigabytesWithOneDecimal() {
        assertEquals("16", ReportDetailsBuilder.gigabytes(16L * (1L shl 30)))
        assertEquals("7.6", ReportDetailsBuilder.gigabytes((7.6 * (1L shl 30)).toLong()))
        assertEquals("", ReportDetailsBuilder.gigabytes(0))
    }

    @Test
    fun theVersionLosesTheNameOfTheSystemOnly() {
        assertEquals("15", ReportDetailsBuilder.versionNumber("Android 15"))
        assertEquals("18.2", ReportDetailsBuilder.versionNumber("iOS 18.2"))
        assertEquals("Ubuntu 24.04", ReportDetailsBuilder.versionNumber("Ubuntu 24.04"))
    }
}
