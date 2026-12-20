package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.platform.DesktopDataDir
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume

/** Every case runs in a temporary home: the real app-data folders are never looked at. */
class DesktopDataDirTest {
    private val posix = "posix" in FileSystems.getDefault().supportedFileAttributeViews()
    private val home: File = Files.createTempDirectory("cavchat-home").toFile()
    private val logs = mutableListOf<String>()

    @AfterTest
    fun cleanUp() {
        home.deleteRecursively()
    }

    private fun resolve(
        os: String = "Mac OS X",
        env: Map<String, String> = emptyMap(),
        props: Map<String, String> = emptyMap(),
        legacyRunning: Boolean = false,
    ): File = DesktopDataDir.resolve(
        env = { env[it] },
        property = { (props + mapOf("os.name" to os, "user.home" to home.path))[it] },
        legacyAppRunning = { legacyRunning },
        log = { logs += it },
    )

    private fun appSupport(name: String) = File(home, "Library/Application Support/$name")

    @Test
    fun aFreshInstallUsesTheNewFolder() {
        assertEquals(appSupport("CavChat"), resolve())
        assertFalse(appSupport("IA Gallery").exists())
        assertTrue(logs.isEmpty())
    }

    @Test
    fun theOldFolderIsRenamedWithItsContents() {
        val old = appSupport("IA Gallery").apply { mkdirs() }
        File(old, "settings.json").writeText("""{"theme":"dark"}""")
        File(old, "chats").mkdirs()
        File(old, "chats/one.json").writeText("hello")
        // Windows has no inode to compare
        val inode = if (posix) Files.getAttribute(old.toPath(), "unix:ino") else null

        val dir = resolve()

        assertEquals(appSupport("CavChat"), dir)
        assertFalse(old.exists())
        assertEquals("""{"theme":"dark"}""", File(dir, "settings.json").readText())
        assertEquals("hello", File(dir, "chats/one.json").readText())
        // a rename, not a copy: the directory is the same file system object
        if (posix) assertEquals(inode, Files.getAttribute(dir.toPath(), "unix:ino"))
        assertTrue(logs.single().startsWith("moved "))
    }

    @Test
    fun anExistingNewFolderWinsAndTheOldOneIsLeftAlone() {
        val old = appSupport("IA Gallery").apply { mkdirs() }
        File(old, "settings.json").writeText("old")
        val new = appSupport("CavChat").apply { mkdirs() }
        File(new, "settings.json").writeText("new")

        assertEquals(new, resolve())
        assertEquals("old", File(old, "settings.json").readText())
        assertEquals("new", File(new, "settings.json").readText())
    }

    @Test
    fun aFailedMoveKeepsUsingTheOldFolder() {
        // Windows ignores a folder's read-only flag: nothing there makes the rename fail
        Assume.assumeTrue("posix", posix)
        val old = appSupport("IA Gallery").apply { mkdirs() }
        File(old, "settings.json").writeText("old")
        // The parent cannot be written: the rename fails.
        val parent = old.parentFile
        assertTrue(parent.setWritable(false))
        try {
            assertEquals(old, resolve())
            assertEquals("old", File(old, "settings.json").readText())
            assertTrue(logs.single().startsWith("could not move "))
        } finally {
            parent.setWritable(true)
        }
    }

    @Test
    fun theOldAppRunningPostponesTheMove() {
        val old = appSupport("IA Gallery").apply { mkdirs() }
        assertEquals(old, resolve(legacyRunning = true))
        assertTrue(old.isDirectory)
        assertFalse(appSupport("CavChat").exists())
        // next launch, with the old app closed
        assertEquals(appSupport("CavChat"), resolve())
        assertFalse(old.exists())
    }

    @Test
    fun theEnvironmentPicksTheFolderAndNothingMoves() {
        val old = appSupport("IA Gallery").apply { mkdirs() }
        val chosen = File(home, "chosen")
        assertEquals(chosen, resolve(env = mapOf("CAVCHAT_DATA_DIR" to chosen.path)))
        assertEquals(chosen, resolve(env = mapOf("IAG_DATA_DIR" to chosen.path)))
        assertEquals(chosen, resolve(props = mapOf("cavchat.dataDir" to chosen.path)))
        assertEquals(
            chosen,
            resolve(env = mapOf("CAVCHAT_DATA_DIR" to chosen.path, "IAG_DATA_DIR" to File(home, "other").path)),
        )
        assertTrue(old.isDirectory)
    }

    @Test
    fun windowsAndLinuxFolders() {
        val appData = File(home, "AppData/Roaming")
        val win = DesktopDataDir.defaults("Windows 11", home.path, appData.path)
        assertEquals(File(appData, "CavChat"), win.current)
        assertEquals(File(appData, "IA Gallery"), win.legacy)
        val linux = DesktopDataDir.defaults("Linux", home.path, null)
        assertEquals(File(home, ".local/share/cavchat"), linux.current)
        assertEquals(File(home, ".local/share/iagallery"), linux.legacy)

        File(linux.legacy, "settings.json").apply { parentFile.mkdirs() }.writeText("x")
        assertEquals(linux.current, resolve(os = "Linux"))
        assertEquals("x", File(linux.current, "settings.json").readText())
    }
}
