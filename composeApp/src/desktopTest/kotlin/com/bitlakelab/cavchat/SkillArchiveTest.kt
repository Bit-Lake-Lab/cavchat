package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.feature.agent.SkillArchive
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Skills shared as zips, as macOS's Finder, `zip` and GitHub make them. */
class SkillArchiveTest {
    private fun zip(vararg entries: Pair<String, ByteArray>, stored: Set<String> = emptySet()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, bytes) ->
                val e = ZipEntry(name)
                if (name in stored) {
                    e.method = ZipEntry.STORED; e.size = bytes.size.toLong(); e.compressedSize = bytes.size.toLong()
                    e.crc = CRC32().apply { update(bytes) }.value
                }
                z.putNextEntry(e); z.write(bytes); z.closeEntry()
            }
            z.setComment("a skill")
        }
        return out.toByteArray()
    }

    @Test
    fun readsDeflatedAndStoredEntriesAndLeavesTheJunkOut() {
        val md = "---\nname: haiku\ndescription: Writes haiku.\n---\n" + "Three lines. ".repeat(400)
        val script = ByteArray(70_000) { (it % 251).toByte() }
        val files = SkillArchive.unzip(
            zip(
                "haiku/" to ByteArray(0),
                "haiku/SKILL.md" to md.encodeToByteArray(),
                "haiku/scripts/index.html" to script,
                "haiku/.DS_Store" to byteArrayOf(1),
                "__MACOSX/haiku/._SKILL.md" to byteArrayOf(1),
                "haiku/empty.txt" to ByteArray(0),
                stored = setOf("haiku/scripts/index.html"),
            ),
        )
        assertEquals(setOf("haiku/SKILL.md", "haiku/scripts/index.html", "haiku/empty.txt"), files.keys)
        assertEquals(md, files.getValue("haiku/SKILL.md").decodeToString())
        assertTrue(files.getValue("haiku/scripts/index.html").contentEquals(script))
    }

    @Test
    fun refusesWhatIsNotAZip() {
        assertFailsWith<SkillArchive.Invalid> { SkillArchive.unzip("---\nname: x\n---".encodeToByteArray()) }
        val good = zip("SKILL.md" to "---\nname: x\ndescription: y\n---\nz".repeat(50).encodeToByteArray())
        // cut in the middle of the data
        assertFailsWith<SkillArchive.Invalid> { SkillArchive.unzip(good.copyOfRange(0, 40) + good.copyOfRange(good.size - 120, good.size)) }
    }
}
