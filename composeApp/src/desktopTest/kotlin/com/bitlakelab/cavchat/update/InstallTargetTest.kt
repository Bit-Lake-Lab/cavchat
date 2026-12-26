package com.bitlakelab.cavchat.update

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class InstallTargetTest {
    private val windowsEnv = mapOf("ProgramFiles" to "C:\\Program Files", "ProgramW6432" to "C:\\Program Files")

    @Test
    fun macBundleFromItsLauncher() {
        val t = InstallTarget.detect("Mac OS X", "/Applications/CavChat.app/Contents/MacOS/CavChat", { null })
        assertEquals(InstallTarget.MacBundle(File("/Applications/CavChat.app")), t)
        assertEquals(File("/Applications/CavChat.app"), t.root)
        // a renamed bundle is replaced where it is, under its name
        assertEquals(
            InstallTarget.MacBundle(File("/Users/me/Apps/CavChat 2.app")),
            InstallTarget.detect("Mac OS X", "/Users/me/Apps/CavChat 2.app/Contents/MacOS/CavChat", { null }),
        )
        assertIs<InstallTarget.Manual>(InstallTarget.detect("Mac OS X", "/opt/cavchat/bin/CavChat", { null }))
    }

    @Test
    fun notInstalledWithoutJpackagesLauncher() {
        for (os in listOf("Mac OS X", "Windows 11", "Linux")) {
            assertIs<InstallTarget.Manual>(InstallTarget.detect(os, null, { null }))
            assertIs<InstallTarget.Manual>(InstallTarget.detect(os, "", { null }))
        }
        assertEquals(null, InstallTarget.Manual("x").root)
    }

    @Test
    fun windowsMsiInstallInProgramFiles() {
        val t = InstallTarget.detect("Windows 11", "C:\\Program Files\\CavChat\\CavChat.exe", windowsEnv::get)
        assertEquals(InstallTarget.WindowsMsi(File("C:\\Program Files\\CavChat\\CavChat.exe")), t)
        assertEquals("C:\\Program Files\\CavChat", t.root!!.path)
        assertIs<InstallTarget.WindowsMsi>(InstallTarget.detect("Windows 10", "c:\\program files\\CavChat\\CavChat.exe", windowsEnv::get))
        // an app image run from elsewhere would not be the one the MSI upgrades
        assertIs<InstallTarget.Manual>(InstallTarget.detect("Windows 11", "C:\\Users\\me\\CavChat\\CavChat.exe", windowsEnv::get))
        assertIs<InstallTarget.Manual>(InstallTarget.detect("Windows 11", "C:\\Program Files\\CavChat\\CavChat.exe", { null }))
    }

    @Test
    fun linuxDebInOpt() {
        val dpkgKnows = { p: String -> p == "/var/lib/dpkg/info/cavchat.list" }
        val t = InstallTarget.detect("Linux", "/opt/cavchat/bin/CavChat", { null }, dpkgKnows)
        assertEquals(InstallTarget.LinuxDeb(File("/opt/cavchat/bin/CavChat")), t)
        assertEquals(File("/opt/cavchat"), t.root)
        assertIs<InstallTarget.Manual>(InstallTarget.detect("Linux", "/opt/cavchat/bin/CavChat", { null }, { false }))
        assertIs<InstallTarget.Manual>(InstallTarget.detect("Linux", "/home/me/CavChat/bin/CavChat", { null }, dpkgKnows))
    }
}
