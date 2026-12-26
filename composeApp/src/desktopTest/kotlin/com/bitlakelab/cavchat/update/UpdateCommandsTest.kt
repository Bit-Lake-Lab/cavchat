package com.bitlakelab.cavchat.update

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateCommandsTest {
    private val unix = !System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Test
    fun macMountsOutOfSightAndChecksOurSignature() {
        assertEquals(
            listOf("/usr/bin/hdiutil", "attach", "-nobrowse", "-readonly", "-noautoopen", "-noverify", "-mountpoint", "/d/mount-1", "/d/C.dmg"),
            MacCommands.attach(File("/d/C.dmg"), File("/d/mount-1")),
        )
        assertEquals(listOf("/usr/bin/hdiutil", "detach", "/d/mount-1", "-force"), MacCommands.detach(File("/d/mount-1"), force = true))
        val verify = MacCommands.verify(File("/Apps/.CavChat.app.update"))
        assertEquals(listOf("/usr/bin/codesign", "--verify", "--deep", "--strict", "--verbose=2"), verify.take(5))
        assertEquals("/Apps/.CavChat.app.update", verify.last())
        val requirement = verify[5]
        assertTrue(requirement.startsWith("-R="))
        assertTrue("identifier \"com.bitlakelab.cavchat\"" in requirement)
        assertTrue("anchor apple generic" in requirement)
        // Developer ID: its intermediate's and its leaf's marker fields, and our team
        assertTrue("certificate 1[field.1.2.840.113635.100.6.2.6]" in requirement)
        assertTrue("certificate leaf[field.1.2.840.113635.100.6.1.13]" in requirement)
        assertTrue("certificate leaf[subject.OU] = \"PG4M46AS57\"" in requirement)
    }

    @Test
    fun macHelperTakesEverythingAsArguments() {
        val cmd = MacCommands.helper(
            File("/d/u.sh"), 42, File("/Apps/Cav Chat.app"), File("/Apps/.Cav Chat.app.update"), File("/d/r.txt"),
            mapOf("CAVCHAT_RUNTIME_DIR" to "/x y", "CAVCHAT_DATA_DIR" to "/data"),
        )
        assertEquals(
            listOf(
                "/bin/sh", "/d/u.sh", "42", "/Apps/Cav Chat.app", "/Apps/.Cav Chat.app.update", "/d/r.txt",
                "--env", "CAVCHAT_DATA_DIR=/data", "--env", "CAVCHAT_RUNTIME_DIR=/x y",
            ),
            cmd,
        )
    }

    @Test
    fun windowsHelperWaitsInstallsAndStartsTheApp() {
        val cmd = WindowsCommands.helper(
            File("C:\\d\\u.ps1"), listOf(10, 20), File("C:\\d\\CavChat-0.2.0-windows-x64.msi"),
            File("C:\\Program Files\\CavChat\\CavChat.exe"), File("C:\\d\\r.txt"), File("C:\\d\\msi.log"),
        )
        assertEquals("powershell.exe", cmd.first())
        assertEquals("C:\\d\\u.ps1", cmd[cmd.indexOf("-File") + 1])
        assertEquals("10,20", cmd[cmd.indexOf("-WaitPids") + 1])
        assertEquals("C:\\Program Files\\CavChat\\CavChat.exe", cmd[cmd.indexOf("-Exe") + 1])
        assertTrue("-ExecutionPolicy" in cmd && "Bypass" in cmd)
        val script = WindowsCommands.HELPER
        assertTrue("'/passive', '/norestart'" in script)
        assertTrue("\$code -eq 3010" in script && "\$code -eq 1641" in script)
        assertTrue(script.trimEnd().endsWith("Start-Process -FilePath \$Exe"))
    }

    @Test
    fun linuxInstallsWithPkexecAptOrDpkg() {
        val deb = File("/home/me/.local/share/cavchat/updates/CavChat-0.2.0-linux-amd64.deb")
        assertEquals(listOf("/usr/bin/pkexec", "/usr/bin/apt-get", "install", "-y", deb.path), LinuxCommands.install(deb, false, true, true))
        assertEquals(listOf("/usr/bin/pkexec", "/usr/bin/dpkg", "-i", deb.path), LinuxCommands.install(deb, false, true, false))
        assertEquals(listOf("/usr/bin/apt-get", "install", "-y", deb.path), LinuxCommands.install(deb, true, false, true))
        assertEquals(listOf("/usr/bin/dpkg", "-i", deb.path), LinuxCommands.install(deb, true, true, false))
        // no pkexec: the desktop's package installer, by hand
        assertNull(LinuxCommands.install(deb, false, false, true))
        assertEquals(listOf("/usr/bin/xdg-open", deb.path), LinuxCommands.open(deb))
        assertEquals("/usr/bin/setsid", LinuxCommands.relaunch(1, File("/opt/cavchat/bin/CavChat"), true).first())
        assertEquals("/bin/sh", LinuxCommands.relaunch(1, File("/opt/cavchat/bin/CavChat"), false).first())
        assertEquals(listOf("cavchat-update", "1", "/opt/cavchat/bin/CavChat"), LinuxCommands.relaunch(1, File("/opt/cavchat/bin/CavChat"), false).takeLast(3))
    }

    /** The macOS helper's swap, run for real with `open` left out: a fake app that is "running", then quits. */
    @Test
    fun macHelperSwapsTheBundleOnceTheAppHasQuit() {
        if (!unix) return
        val dir = Files.createTempDirectory("cavchat-swap").toFile()
        try {
            val app = File(dir, "Cav Chat.app").apply { File(this, "Contents").mkdirs(); File(this, "Contents/version").writeText("old") }
            val staged = File(dir, ".Cav Chat.app.update").apply { File(this, "Contents").mkdirs(); File(this, "Contents/version").writeText("new") }
            val result = File(dir, "result.txt")
            val opened = File(dir, "opened.txt")
            val script = File(dir, "u.sh").apply {
                writeText(MacCommands.HELPER.replace("exec /usr/bin/open -n \"\$@\" \"\$app\"", "echo \"\$@\" \"\$app\" > '${opened.path}'"))
            }
            val running = ProcessBuilder("sleep", "1").start()
            val helper = ProcessBuilder(MacCommands.helper(script, running.pid(), app, staged, result, mapOf("CAVCHAT_DATA_DIR" to "/d"))).start()
            // it waits for the app
            Thread.sleep(400)
            assertEquals("old", File(app, "Contents/version").readText())
            assertTrue(helper.waitFor(20, TimeUnit.SECONDS))
            assertEquals("new", File(app, "Contents/version").readText())
            assertEquals("ok", result.readText().trim())
            assertFalse(staged.exists())
            assertEquals(listOf("Cav Chat.app", "opened.txt", "result.txt", "u.sh"), dir.list()!!.sorted())
            assertEquals("--env CAVCHAT_DATA_DIR=/d ${app.path}", opened.readText().trim())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A staged bundle that can't be moved in: the installed app is put back, and opened. */
    @Test
    fun macHelperPutsTheOldBundleBackWhenTheSwapFails() {
        if (!unix) return
        val dir = Files.createTempDirectory("cavchat-swap").toFile()
        try {
            val app = File(dir, "CavChat.app").apply { File(this, "Contents").mkdirs(); File(this, "Contents/version").writeText("old") }
            val result = File(dir, "result.txt")
            val script = File(dir, "u.sh").apply { writeText(MacCommands.HELPER.replace("exec /usr/bin/open -n", "exec /bin/echo")) }
            val helper = ProcessBuilder(MacCommands.helper(script, 999_999_999, app, File(dir, "missing.app"), result, emptyMap())).start()
            assertTrue(helper.waitFor(20, TimeUnit.SECONDS))
            assertEquals("failed:swap", result.readText().trim())
            assertEquals("old", File(app, "Contents/version").readText())
            assertEquals(listOf("CavChat.app", "result.txt", "u.sh"), dir.list()!!.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Linux's relaunch waits for the app, then starts the launcher. */
    @Test
    fun linuxRelaunchStartsTheLauncherOnceTheAppHasQuit() {
        if (!unix) return
        val dir = Files.createTempDirectory("cavchat-relaunch").toFile()
        try {
            val marker = File(dir, "started")
            val launcher = File(dir, "CavChat").apply { writeText("#!/bin/sh\necho started > '${marker.path}'\n"); setExecutable(true) }
            val running = ProcessBuilder("sleep", "1").start()
            val helper = ProcessBuilder(LinuxCommands.relaunch(running.pid(), launcher, hasSetsid = false)).start()
            Thread.sleep(400)
            assertFalse(marker.exists())
            assertTrue(helper.waitFor(20, TimeUnit.SECONDS))
            assertEquals("started", marker.readText().trim())
        } finally {
            dir.deleteRecursively()
        }
    }
}
