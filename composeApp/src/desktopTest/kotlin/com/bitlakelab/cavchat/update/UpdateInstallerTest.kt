package com.bitlakelab.cavchat.update

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The install steps per OS against stand-in commands: what runs, in which order, and what comes out. */
class UpdateInstallerTest {
    private val dir: File = Files.createTempDirectory("cavchat-installer").toFile()
    private val updates = File(dir, "data/updates").apply { mkdirs() }
    private val apps = File(dir, "Applications").apply { mkdirs() }
    private val bundle = File(apps, "CavChat.app").apply { File(this, "Contents").mkdirs() }
    private val me = System.getProperty("user.name")

    private val ran = mutableListOf<List<String>>()
    private val spawned = mutableListOf<List<String>>()
    private var answer: (List<String>) -> CommandResult = { CommandResult(0, "") }
    private val commands = Commands { cmd, _ -> ran += cmd; answer(cmd) }
    private val spawner = Spawner { cmd, _ -> spawned += cmd }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun installer(user: String = me, root: Boolean = false, tools: Set<String> = emptySet()) = UpdateInstaller(
        updates, commands, spawner, pid = 777, env = mapOf("CAVCHAT_DATA_DIR" to "/d", "HOME" to "/h", "IAG_DATA_DIR" to "/old"),
        userName = user, isRoot = { root }, canRun = { it in tools },
    )

    /** hdiutil attach makes the mount with the DMG's app in it; ditto copies it. */
    private fun fakeMac(verifyExit: Int = 0, attachExit: Int = 0) = { cmd: List<String> ->
        when (cmd[0]) {
            "/usr/bin/hdiutil" -> if (cmd[1] == "attach") {
                if (attachExit == 0) File(cmd[cmd.indexOf("-mountpoint") + 1], "CavChat.app/Contents").mkdirs()
                CommandResult(attachExit, if (attachExit == 0) "" else "hdiutil: attach failed - image not recognized")
            } else {
                File(cmd[2]).deleteRecursively(); CommandResult(0, "")
            }
            "/usr/bin/ditto" -> { File(cmd[2], "Contents/new").apply { parentFile.mkdirs() }.writeText("new"); CommandResult(0, "") }
            "/usr/bin/codesign" -> CommandResult(verifyExit, if (verifyExit == 0) "valid on disk" else "test-requirement: code failed to satisfy specified code requirement(s)")
            else -> CommandResult(0, "")
        }
    }

    @Test
    fun macStagesTheCheckedAppNextToTheInstalledOne() = runBlocking<Unit> {
        answer = fakeMac()
        val dmg = File(updates, "CavChat-0.2.0-macos-arm64.dmg").apply { writeText("dmg") }
        val outcome = installer().install(InstallTarget.MacBundle(bundle), dmg)
        assertIs<InstallOutcome.Restart>(outcome)
        assertEquals(listOf("/usr/bin/hdiutil", "/usr/bin/ditto", "/usr/bin/codesign", "/usr/bin/hdiutil"), ran.map { it[0] })
        val staged = File(apps, ".CavChat.app.update")
        assertEquals(staged.path, ran[1][2])
        assertEquals(staged.path, ran[2].last())
        assertEquals("detach", ran[3][1])
        assertTrue(File(staged, "Contents/new").isFile)
        // nothing is replaced before the app quits
        assertTrue(spawned.isEmpty())
        assertFalse(File(bundle, "Contents/new").exists())
        outcome.handOver(emptyList())
        val helper = spawned.single()
        assertEquals(
            listOf("/bin/sh", File(updates, "cavchat-update.sh").path, "777", bundle.path, staged.path, File(updates, UpdateInstaller.RESULT_FILE).path,
                "--env", "CAVCHAT_DATA_DIR=/d", "--env", "IAG_DATA_DIR=/old"),
            helper,
        )
        assertEquals(MacCommands.HELPER, File(updates, "cavchat-update.sh").readText())
        // the mount point is gone
        assertTrue(updates.listFiles().orEmpty().none { it.name.startsWith("mount-") })
    }

    @Test
    fun macRefusesAnAppWeDidNotSign() = runBlocking<Unit> {
        answer = fakeMac(verifyExit = 3)
        val outcome = installer().install(InstallTarget.MacBundle(bundle), File(updates, "C.dmg").apply { writeText("dmg") })
        assertIs<InstallOutcome.Failed>(outcome)
        assertEquals(FailReason.Signature, outcome.reason)
        assertFalse(File(apps, ".CavChat.app.update").exists())
        assertEquals("detach", ran.last()[1])
        assertTrue(spawned.isEmpty())
    }

    @Test
    fun macReportsADmgThatDoesNotMount() = runBlocking<Unit> {
        answer = fakeMac(attachExit = 1)
        val outcome = installer().install(InstallTarget.MacBundle(bundle), File(updates, "C.dmg").apply { writeText("dmg") })
        assertIs<InstallOutcome.Failed>(outcome)
        assertEquals(FailReason.Install, outcome.reason)
        assertEquals(1, ran.size)
    }

    @Test
    fun macOpensTheDmgInFinderWhenItCannotReplaceTheBundle() = runBlocking<Unit> {
        val dmg = File(updates, "C.dmg").apply { writeText("dmg") }
        // another user's bundle
        val outcome = installer(user = "someone-else").install(InstallTarget.MacBundle(bundle), dmg)
        assertEquals(InstallOutcome.Manual(ManualKind.MacDmg, dmg), outcome)
        assertEquals(listOf(listOf("/usr/bin/open", dmg.path)), ran)
        // a translocated or read-only app is not replaced either
        assertFalse(installer().canReplace(File("/private/var/folders/x/AppTranslocation/ABC/d/CavChat.app")))
        assertTrue(installer().canReplace(bundle))
        apps.setWritable(false)
        try {
            assertFalse(installer().canReplace(bundle))
        } finally {
            apps.setWritable(true)
        }
    }

    @Test
    fun windowsHandsTheMsiToTheHelper() = runBlocking<Unit> {
        val msi = File(updates, "CavChat-0.2.0-windows-x64.msi").apply { writeText("msi") }
        val exe = File("C:\\Program Files\\CavChat\\CavChat.exe")
        val outcome = installer().install(InstallTarget.WindowsMsi(exe), msi)
        assertIs<InstallOutcome.Restart>(outcome)
        assertTrue(ran.isEmpty())
        outcome.handOver(listOf(4242))
        val cmd = spawned.single()
        assertEquals("777,4242", cmd[cmd.indexOf("-WaitPids") + 1])
        assertEquals(msi.path, cmd[cmd.indexOf("-Msi") + 1])
        assertEquals(exe.path, cmd[cmd.indexOf("-Exe") + 1])
        assertEquals(WindowsCommands.HELPER, File(updates, "cavchat-update.ps1").readText())
    }

    @Test
    fun linuxInstallsThroughPkexecThenStartsAgain() = runBlocking<Unit> {
        val deb = File(updates, "CavChat-0.2.0-linux-amd64.deb").apply { writeText("deb") }
        val launcher = File("/opt/cavchat/bin/CavChat")
        val outcome = installer(tools = setOf("/usr/bin/pkexec", "/usr/bin/apt-get", "/usr/bin/setsid")).install(InstallTarget.LinuxDeb(launcher), deb)
        assertIs<InstallOutcome.Restart>(outcome)
        assertEquals(listOf(listOf("/usr/bin/pkexec", "/usr/bin/apt-get", "install", "-y", deb.path)), ran)
        outcome.handOver(emptyList())
        assertEquals(LinuxCommands.relaunch(777, launcher, hasSetsid = true), spawned.single())
    }

    @Test
    fun linuxAsRootInstallsDirectly() = runBlocking<Unit> {
        val deb = File(updates, "C.deb").apply { writeText("deb") }
        assertIs<InstallOutcome.Restart>(installer(root = true).install(InstallTarget.LinuxDeb(File("/opt/cavchat/bin/CavChat")), deb))
        assertEquals(listOf(listOf("/usr/bin/dpkg", "-i", deb.path)), ran)
    }

    @Test
    fun linuxPasswordWindowClosedIsACancel() = runBlocking<Unit> {
        answer = { CommandResult(126, "") }
        val outcome = installer(tools = setOf("/usr/bin/pkexec")).install(InstallTarget.LinuxDeb(File("/opt/cavchat/bin/CavChat")), File(updates, "C.deb"))
        assertEquals(FailReason.Cancelled, (outcome as InstallOutcome.Failed).reason)
    }

    @Test
    fun linuxWithoutPkexecOrPermissionOpensThePackageInstaller() = runBlocking<Unit> {
        val deb = File(updates, "C.deb").apply { writeText("deb") }
        assertEquals(InstallOutcome.Manual(ManualKind.LinuxDeb, deb), installer().install(InstallTarget.LinuxDeb(File("/opt/cavchat/bin/CavChat")), deb))
        assertEquals(listOf(listOf("/usr/bin/xdg-open", deb.path)), ran)
        ran.clear()
        answer = { if (it[0] == "/usr/bin/pkexec") CommandResult(127, "Error executing command as another user: Not authorized") else CommandResult(0, "") }
        assertEquals(
            InstallOutcome.Manual(ManualKind.LinuxDeb, deb),
            installer(tools = setOf("/usr/bin/pkexec")).install(InstallTarget.LinuxDeb(File("/opt/cavchat/bin/CavChat")), deb),
        )
        assertEquals(listOf("/usr/bin/pkexec", "/usr/bin/xdg-open"), ran.map { it[0] })
        // no package installer either: an error, and the website
        ran.clear()
        answer = { CommandResult(if (it[0] == "/usr/bin/xdg-open") 3 else 127, "no method available for opening") }
        assertEquals(FailReason.Install, (installer().install(InstallTarget.LinuxDeb(File("/opt/cavchat/bin/CavChat")), deb) as InstallOutcome.Failed).reason)
    }

    @Test
    fun linuxInstallFailureIsReported() = runBlocking<Unit> {
        answer = { CommandResult(100, "E: dpkg was interrupted") }
        val outcome = installer(tools = setOf("/usr/bin/pkexec", "/usr/bin/apt-get")).install(InstallTarget.LinuxDeb(File("/opt/cavchat/bin/CavChat")), File(updates, "C.deb"))
        assertIs<InstallOutcome.Failed>(outcome)
        assertEquals(FailReason.Install, outcome.reason)
        assertTrue("apt-get exit 100" in outcome.detail, outcome.detail)
    }
}
