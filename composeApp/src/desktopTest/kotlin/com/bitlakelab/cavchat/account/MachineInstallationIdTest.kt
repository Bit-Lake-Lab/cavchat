package com.bitlakelab.cavchat.account

import com.bitlakelab.cavchat.platform.DesktopPlatform
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Os
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.settings.SettingsRepository
import java.nio.file.Files as JFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MachineInstallationIdTest {
    private val machine = "12345678-9abc-def0-1234-56789abcdef0"

    @Test
    fun derivesSha256OfProductMachineAndUser() {
        // Same vectors as CavCode's test/device.test.ts.
        assertEquals("YFyhM9AR36GOnHN6B5dSti5e-8fkOuruVzw2zQ0fttc", MachineInstallationId.derive("cavchat", machine, "ana"))
        assertEquals("s-Jg-dxE9057zEVJv_tdrhZMKxX0DIPIVapZ4MxoUbw", MachineInstallationId.derive("cavcode", machine, "ana"))
        assertNotEquals(MachineInstallationId.derive("cavchat", machine, "ana"), MachineInstallationId.derive("cavchat", machine, "bob"))
        assertTrue(Regex("^[A-Za-z0-9_-]{43}$").matches(MachineInstallationId.derive("cavchat", machine, "ana")))
    }

    @Test
    fun machineIdsAreTrimmedLowerCasedAndPlaceholdersRefused() {
        assertEquals(machine, MachineInstallationId.normalize(" ${machine.uppercase()}\n"))
        assertEquals("0123456789abcdef0123456789abcdef", MachineInstallationId.normalize("0123456789abcdef0123456789abcdef\n"))
        for (bad in listOf(null, "", "  ", "uninitialized", "00000000-0000-0000-0000-000000000000", "ffffffffffffffff", "abc123", "not-a-hex-id-at-all")) {
            assertNull(MachineInstallationId.normalize(bad), "$bad")
        }
    }

    @Test
    fun readsTheMachineIdFromIoregAndRegOutput() {
        val ioreg = """
            +-o Mac16,1  <class IOPlatformExpertDevice, id 0x100000245, registered, matched, active, busy 0 (2 ms), retain 39>
                {
                  "IOPlatformSerialNumber" = "XXXXXXXXXX"
                  "IOPlatformUUID" = "${machine.uppercase()}"
                  "model" = <"Mac16,1">
                }
        """.trimIndent()
        assertEquals(machine, MachineInstallationId.parseIoPlatformUuid(ioreg))
        assertNull(MachineInstallationId.parseIoPlatformUuid("no uuid here"))
        assertNull(MachineInstallationId.parseIoPlatformUuid(null))
        val reg = "\r\nHKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography\r\n    MachineGuid    REG_SZ    $machine\r\n\r\n"
        assertEquals(machine, MachineInstallationId.parseMachineGuid(reg))
        assertNull(MachineInstallationId.parseMachineGuid("ERROR: The system was unable to find the specified registry key or value."))
    }

    @Test
    fun thisComputerGetsTheSameIdEveryTime() {
        val os = System.getProperty("os.name")
        val id = MachineInstallationId.machineId(os)
        if (os.startsWith("Mac")) assertTrue(id != null && Regex("^[0-9a-f-]{36}$").matches(id), "$id")
        if (id == null) return assertNull(MachineInstallationId.get())
        val user = System.getProperty("user.name").trim()
        assertEquals(MachineInstallationId.derive("cavchat", id, user), MachineInstallationId.get())
        assertEquals(MachineInstallationId.get(), MachineInstallationId.get())
        // CavCode on the same computer is another device.
        assertNotEquals(MachineInstallationId.derive("cavcode", id, user), MachineInstallationId.get())
    }

    @Test
    fun theDesktopMakesNewIdsFromTheComputer() {
        val dir = JFiles.createTempDirectory("cavchat-installation-").toFile()
        val previous = System.getProperty("cavchat.dataDir")
        System.setProperty("cavchat.dataDir", dir.path)
        try {
            val expected = MachineInstallationId.get()
            val first = SettingsRepository(DesktopPlatform()).installationId()
            if (expected != null) assertEquals(expected, first) else assertTrue(UUID.matches(first), first)
            // A new data folder on the same computer: the same id, when the computer has one.
            dir.resolve("settings.json").delete()
            val second = SettingsRepository(DesktopPlatform()).installationId()
            if (expected != null) assertEquals(first, second) else assertNotEquals(first, second)
        } finally {
            if (previous == null) System.clearProperty("cavchat.dataDir") else System.setProperty("cavchat.dataDir", previous)
            dir.deleteRecursively()
        }
    }

    @Test
    fun aKeptIdIsNeverReplaced() {
        val platform = ScratchPlatform(newId = "derived-0000000001")
        Files.writeText(Files.join(platform.dataDir, "settings.json"), """{"installationId": "0b4f8c52-1111-4222-8333-944455556666"}""")
        val settings = SettingsRepository(platform)
        assertEquals("0b4f8c52-1111-4222-8333-944455556666", settings.installationId())
        assertEquals("0b4f8c52-1111-4222-8333-944455556666", SettingsRepository(platform).installationId())
        assertEquals(0, platform.made)
    }

    @Test
    fun aNewIdIsMadeOnceByThePlatformAndKept() {
        val platform = ScratchPlatform(newId = "derived-0000000001")
        assertEquals("derived-0000000001", SettingsRepository(platform).installationId())
        assertEquals("derived-0000000001", SettingsRepository(platform).installationId())
        assertEquals(1, platform.made)
    }

    @Test
    fun otherPlatformsKeepARandomUuid() {
        val platform = ScratchPlatform(newId = null)
        val a = platform.newInstallationId()
        assertTrue(UUID.matches(a), a)
        assertNotEquals(a, platform.newInstallationId())
    }

    /** A platform in a scratch folder whose new installation ids are [newId], or the default (random) without one. */
    private class ScratchPlatform(private val newId: String?) : Platform {
        var made = 0
        override val os = Os.Desktop
        override val description = "test"
        override val totalRamBytes = 0L
        override val dataDir: String = JFiles.createTempDirectory("cavchat-installation-").toFile().apply { deleteOnExit() }.path
        override val defaultSourceUrl = "http://127.0.0.1:8787"
        override val isEmulator = false
        override fun newInstallationId(): String {
            made++
            return newId ?: super.newInstallationId()
        }
    }

    private companion object {
        val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
    }
}
