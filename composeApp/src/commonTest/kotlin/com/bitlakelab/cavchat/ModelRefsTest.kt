package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.engine.ModelRefs
import kotlin.test.Test
import kotlin.test.assertEquals

class ModelRefsTest {
    @Test
    fun theUnifiedCatalogsReferencesById() {
        val c = parseCatalog(
            """{"version":4,"models":[
                {"id":"pocket-tts-100m","ref":"pocket-tts-en@v1","kind":"text_to_speech"},
                {"id":"gemma-4-e2b-it","ref":"gemma-4-e2b-it@v2"},
                {"id":"no-ref"}]}""",
        )
        assertEquals(mapOf("pocket-tts-100m" to "pocket-tts-en@v1", "gemma-4-e2b-it" to "gemma-4-e2b-it@v2"), ModelRefs.of(c.models))
        assertEquals("pocket-tts-en", ModelRefs.name("pocket-tts-en@v1"))
        assertEquals("gemma-4-e2b-it", ModelRefs.name("gemma-4-e2b-it@v2#52c8"))
        assertEquals("gemma-3-1b-it", ModelRefs.name("gemma-3-1b-it"))
    }
}
