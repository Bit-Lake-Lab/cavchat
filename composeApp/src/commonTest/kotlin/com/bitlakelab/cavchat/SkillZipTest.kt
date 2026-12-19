package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.feature.agent.SkillArchive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A zipped skill unpacked on every platform (zlib on iOS, java.util.zip elsewhere). */
@OptIn(ExperimentalEncodingApi::class)
class SkillZipTest {
    /** Python's zipfile: haiku/SKILL.md deflated, haiku/notes.txt stored. */
    private val zip = Base64.decode("UEsDBBQAAAAIAAAAIQDmLR3RTwAAALMDAAAOAAAAaGFpa3UvU0tJTEwubWTT1dXlykvMTbVSyEjMzC7lSkktTi7KLCjJzM+zUggvyixJLYbI6HHpApWGZBSlpirkZOalFusopGWWpSoUp5al5oGZegqjsqOyo7K0lgUAUEsDBBQAAAAAAAAAIQCD1AT3CgAAAAoAAAAPAAAAaGFpa3Uvbm90ZXMudHh0a2VwdCBhcyBpc1BLAQIUAxQAAAAIAAAAIQDmLR3RTwAAALMDAAAOAAAAAAAAAAAAAACAAQAAAABoYWlrdS9TS0lMTC5tZFBLAQIUAxQAAAAAAAAAIQCD1AT3CgAAAAoAAAAPAAAAAAAAAAAAAACAAXsAAABoYWlrdS9ub3Rlcy50eHRQSwUGAAAAAAIAAgB5AAAAsgAAAAAA")

    @Test
    fun unpacksDeflatedAndStoredEntries() {
        val files = SkillArchive.unzip(zip)
        assertEquals(setOf("haiku/SKILL.md", "haiku/notes.txt"), files.keys)
        val md = files.getValue("haiku/SKILL.md").decodeToString()
        assertTrue(md.startsWith("---\nname: haiku\n"), md)
        assertEquals(30, Regex("five seven five").findAll(md).count())
        assertEquals("kept as is", files.getValue("haiku/notes.txt").decodeToString())
    }
}
