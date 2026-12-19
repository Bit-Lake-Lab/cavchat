package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.FirstPick
import com.bitlakelab.cavchat.catalog.Product
import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.models.ModelStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** As the hub has it: chat has a small and a medium tier and no large one. */
private val TIERED = """
{"version": 4, "models": [
  {"id": "smollm2-135m-instruct", "ref": "smollm2-135m-instruct@v1", "kind": "chat", "products": ["chat"],
   "capabilities": {"text": true}, "min_ram_gb": 4},
  {"id": "gemma-4-e2b-it", "ref": "gemma-4-e2b-it@v1", "kind": "chat", "products": ["chat"],
   "capabilities": {"text": true, "vision": true, "audio": true}, "min_ram_gb": 8, "recommended": {"chat": "small"}},
  {"id": "gemma-4-e4b-it", "ref": "gemma-4-e4b-it@v1", "kind": "chat", "products": ["chat"],
   "capabilities": {"text": true, "vision": true, "audio": true}, "min_ram_gb": 12, "recommended": {"chat": "medium"}},
  {"id": "qwen3.5-9b", "ref": "qwen3.5-9b@v1", "kind": "chat", "products": ["chat", "code"],
   "capabilities": {"text": true, "tools": true}, "min_ram_gb": 16, "recommended": {"code": "large"}}
]}
""".trimIndent()

private const val GIB = 1024L * 1024 * 1024

class FirstPickTest {
    private val models = parseCatalog(TIERED).models

    private fun pick(ramGb: Double) = FirstPick.choose(models, Product.CHAT, (ramGb * GIB).toLong())?.id

    @Test
    fun theHighestTierThatFits() {
        assertEquals("gemma-4-e4b-it", pick(36.0))
        assertEquals("gemma-4-e4b-it", pick(16.0))
        // a "12 GB" machine reports a little less
        assertEquals("gemma-4-e4b-it", pick(11.4))
        assertEquals("gemma-4-e2b-it", pick(8.0))
        assertEquals("gemma-4-e2b-it", pick(7.4))
        assertNull(pick(4.0))
        // with the memory unknown, the smallest recommended
        assertEquals("gemma-4-e2b-it", FirstPick.choose(models, Product.CHAT, 0)?.id)
        // another product's tiers are its own
        assertEquals("qwen3.5-9b", FirstPick.choose(models, Product.CODE, 32 * GIB)?.id)
    }

    @Test
    fun theChatStartsOnTheRecommendedModelWhenNoneIsInstalled() = runTest {
        val app = TestApp(backgroundScope, catalogJson = TIERED, ramGb = 16, runtime = { FakeMeshClient(null, 1, 1) }).start()
        val host = ModelHost(listOf("llm_chat"), null, app.models, app.catalog, app.settings, backgroundScope)
        assertEquals("gemma-4-e4b-it", host.selected.first { it != null }!!.id)

        val small = TestApp(backgroundScope, catalogJson = TIERED, ramGb = 8, runtime = { FakeMeshClient(null, 1, 1) }).start()
        val onSmall = ModelHost(listOf("llm_chat"), null, small.models, small.catalog, small.settings, backgroundScope)
        assertEquals("gemma-4-e2b-it", onSmall.selected.first { it != null }!!.id)
    }

    @Test
    fun anInstalledModelComesFirst() = runTest {
        val app = TestApp(backgroundScope, catalogJson = TIERED, ramGb = 16, runtime = { FakeMeshClient(null, 1, 1) }).start()
        app.models.download(app.catalog.entry("smollm2-135m-instruct")!!)
        app.models.status.first { it["smollm2-135m-instruct"] is ModelStatus.Installed }
        val host = ModelHost(listOf("llm_chat"), null, app.models, app.catalog, app.settings, backgroundScope)
        assertEquals("smollm2-135m-instruct", host.selected.first { it != null }!!.id)
    }
}
