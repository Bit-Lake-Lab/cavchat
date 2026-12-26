package com.bitlakelab.cavchat.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateManifestTest {
    private val url = "https://cavchat-api.bitlakelab.com/v1/downloads"

    /** The manifest as the API serves it (0.1.1, 2026-12-26). */
    private val today = """
        {"platforms":[
          {"id":"macos","kind":"desktop","status":"available","version":"0.1.1","url":"https://cavchat-api.bitlakelab.com/v1/downloads/macos/file",
           "file_name":"CavChat-0.1.1-macos-arm64.dmg","size":174926012,"sha256":"8c028e85c393e1f7a2bb8e9cafd8f973405498f5c4f217b8de79344df7857f15","released_at":"2026-12-26T05:07:59Z"},
          {"id":"windows","kind":"desktop","status":"available","version":"0.1.1","url":"https://cavchat-api.bitlakelab.com/v1/downloads/windows/file",
           "file_name":"CavChat-0.1.1-windows-x64.msi","size":188299080,"sha256":"01CADD74248DEE11DBFA459BF9A64A7643395B24A8B9225232191AAFE8EDD50F","released_at":"2026-12-26T05:09:03Z"},
          {"id":"linux","kind":"desktop","status":"available","version":"0.1.1","url":"https://cavchat-api.bitlakelab.com/v1/downloads/linux/file",
           "file_name":"CavChat-0.1.1-linux-amd64.deb","size":154737870,"sha256":"415539747e0ddcfdbb3da4830ae6199e29250d366e8e9447f4e79b9676250c4f","released_at":"2026-12-26T05:10:12Z"},
          {"id":"android","kind":"store","status":"coming_soon","url":null},
          {"id":"ios","kind":"store","status":"coming_soon","url":null}
        ]}
    """.trimIndent()

    private fun entry(fields: String) = """{"platforms":[{"id":"linux","kind":"desktop","status":"available",$fields}]}"""
    private val ok = "\"version\":\"0.2.0\",\"file_name\":\"CavChat-0.2.0-linux-amd64.deb\",\"size\":10,\"sha256\":\"${"a".repeat(64)}\""

    @Test
    fun readsTodaysManifestForEachDesktop() {
        val mac = UpdateManifest.parse(today, "macos", url, "aarch64")!!
        assertEquals("0.1.1", mac.version)
        assertEquals("CavChat-0.1.1-macos-arm64.dmg", mac.fileName)
        assertEquals(174926012, mac.size)
        assertEquals("https://cavchat-api.bitlakelab.com/v1/downloads/macos/file", mac.url)
        assertEquals("2026-12-26T05:07:59Z", mac.releasedAt)
        val win = UpdateManifest.parse(today, "windows", url, "amd64")!!
        // the sha256 is kept in lower case
        assertEquals("01cadd74248dee11dbfa459bf9a64a7643395b24a8b9225232191aafe8edd50f", win.sha256)
        assertEquals("CavChat-0.1.1-linux-amd64.deb", UpdateManifest.parse(today, "linux", url, "amd64")!!.fileName)
    }

    @Test
    fun storeEntriesAndUnknownPlatformsAreNotReleases() {
        assertNull(UpdateManifest.parse(today, "android", url, "aarch64"))
        assertNull(UpdateManifest.parse(today, "freebsd", url, "amd64"))
        assertNull(UpdateManifest.parse("not json", "linux", url, "amd64"))
        assertNull(UpdateManifest.parse("{}", "linux", url, "amd64"))
        assertNull(UpdateManifest.parse("[]", "linux", url, "amd64"))
    }

    @Test
    fun anInstallerForAnotherCpuIsNotOffered() {
        assertNull(UpdateManifest.parse(today, "macos", url, "x86_64"))
        assertNull(UpdateManifest.parse(today, "linux", url, "aarch64"))
        assertTrue(UpdateManifest.archMatches("CavChat-1.0.0.deb", "aarch64"))
        assertTrue(UpdateManifest.archMatches("CavChat-1.0.0-linux-x86_64.deb", "amd64"))
        assertFalse(UpdateManifest.archMatches("CavChat-1.0.0-linux-x86_64.deb", "aarch64"))
        assertFalse(UpdateManifest.archMatches("CavChat-1.0.0-arm64.dmg", "ppc64le"))
    }

    @Test
    fun takesOnlyCompleteAvailableDesktopEntries() {
        assertEquals("0.2.0", UpdateManifest.parse(entry(ok), "linux", url, "amd64")?.version)
        // coming soon, or another kind
        assertNull(UpdateManifest.parse(entry(ok).replace("available", "coming_soon"), "linux", url, "amd64"))
        assertNull(UpdateManifest.parse(entry(ok).replace("\"desktop\"", "\"store\""), "linux", url, "amd64"))
        // version
        assertNull(UpdateManifest.parse(entry(ok.replace("0.2.0\"", "0.2\"")), "linux", url, "amd64"))
        assertNull(UpdateManifest.parse(entry(ok.replace("\"version\":\"0.2.0\",", "")), "linux", url, "amd64"))
        // size
        assertNull(UpdateManifest.parse(entry(ok.replace("\"size\":10", "\"size\":0")), "linux", url, "amd64"))
        assertNull(UpdateManifest.parse(entry(ok.replace("\"size\":10", "\"size\":${UpdateManifest.MAX_SIZE + 1}")), "linux", url, "amd64"))
        // sha256
        assertNull(UpdateManifest.parse(entry(ok.replace("a".repeat(64), "a".repeat(63))), "linux", url, "amd64"))
        assertNull(UpdateManifest.parse(entry(ok.replace("a".repeat(64), "g".repeat(64))), "linux", url, "amd64"))
    }

    @Test
    fun fileNamesStayInTheDownloadFolderAndMatchThePlatform() {
        for (bad in listOf("../CavChat.deb", "sub/CavChat.deb", "..\\\\CavChat.deb", ".CavChat.deb", "CavChat.dmg", "CavChat.deb.exe", "")) {
            assertNull(UpdateManifest.parse(entry(ok.replace("CavChat-0.2.0-linux-amd64.deb", bad)), "linux", url, "amd64"), bad)
        }
    }

    @Test
    fun urlIsHttpsOrTheApisOwnRoute() {
        // missing: the API's route next to the manifest
        assertEquals("$url/linux/file", UpdateManifest.parse(entry(ok), "linux", url, "amd64")?.url)
        assertEquals("$url/linux/file", UpdateManifest.parse(entry(ok), "linux", "$url/?x=1", "amd64")?.url)
        // http only with allowHttp (a debug build's test manifest)
        val http = entry("$ok,\"url\":\"http://127.0.0.1:8080/x.deb\"")
        assertEquals("$url/linux/file", UpdateManifest.parse(http, "linux", url, "amd64")?.url)
        assertEquals("http://127.0.0.1:8080/x.deb", UpdateManifest.parse(http, "linux", url, "amd64", allowHttp = true)?.url)
        assertNull(UpdateManifest.parse(entry(ok), "linux", "http://127.0.0.1:8080/m.json", "amd64"))
        assertNull(UpdateManifest.parse(entry("$ok,\"url\":\"file:///etc/passwd\""), "linux", "http://127.0.0.1/m", "amd64"))
        assertEquals(
            "http://127.0.0.1/m/linux/file",
            UpdateManifest.parse(entry("$ok,\"url\":\"file:///etc/passwd\""), "linux", "http://127.0.0.1/m", "amd64", allowHttp = true)?.url,
        )
    }

    @Test
    fun versionsCompareAsNumbers() {
        assertTrue(UpdateManifest.isNewer("0.1.2", "0.1.1"))
        assertTrue(UpdateManifest.isNewer("0.1.10", "0.1.9"))
        assertTrue(UpdateManifest.isNewer("0.2.0", "0.1.99"))
        assertTrue(UpdateManifest.isNewer("1.0.0", "0.9.9"))
        assertTrue(UpdateManifest.isNewer("0.1.2", "0.1.2-rc.1"))
        assertTrue(UpdateManifest.isNewer("0.1.2-rc.2", "0.1.2-rc.1"))
        assertFalse(UpdateManifest.isNewer("0.1.1", "0.1.1"))
        assertFalse(UpdateManifest.isNewer("0.1.0", "0.1.1"))
        assertFalse(UpdateManifest.isNewer("0.1.9", "0.1.10"))
        assertFalse(UpdateManifest.isNewer("dev", "0.1.1"))
        assertFalse(UpdateManifest.isNewer("0.1.2", "unknown"))
        assertFalse(UpdateManifest.isNewer("0.2", "0.1.1"))
    }

    @Test
    fun platformForThisOs() {
        assertEquals("macos", UpdateManifest.platformFor("Mac OS X"))
        assertEquals("windows", UpdateManifest.platformFor("Windows 11"))
        assertEquals("linux", UpdateManifest.platformFor("Linux"))
        assertNull(UpdateManifest.platformFor("FreeBSD"))
    }
}
