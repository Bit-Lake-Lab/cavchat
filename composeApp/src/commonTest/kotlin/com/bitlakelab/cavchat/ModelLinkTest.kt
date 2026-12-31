package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.engine.LinkAsk
import com.bitlakelab.cavchat.engine.LinkErrors
import com.bitlakelab.cavchat.engine.LinkReport
import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.models.LinkAdder
import com.bitlakelab.cavchat.models.ModelStatus
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reports as serve 0.14.0 writes them. */
object LinkReports {
    const val URL = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF"
    const val GOOD = """{"url":"$URL","id":"hf-qwen3","name":"Qwen3 0.6B","publisher":"hf","repo":"unsloth/Qwen3-0.6B-GGUF",
        "page":"$URL","license":"apache-2.0","supported":true,"checked":true,"installed":false,"kind":"chat","context_length":40960,
        "capabilities":{"text":true,"tools":true,"thinking":true,"vision":false},"file":"q4.gguf",
        "variants":[{"file":"q4.gguf","size_bytes":400000000,"default":true},{"file":"q8.gguf","size_bytes":640000000,"default":false}],
        "size_bytes":400000000,"installed_bytes":410000000,"bytes_needed":900000000,"bytes_free":500000000,"notes":["its page asks for credit"],"suggestions":[]}"""
    const val BAD = """{"url":"https://x","id":"b","name":"bart","publisher":"hf","supported":false,"code":"MESH-E-UNSUPPORTED",
        "reason":"model_type 'bart' is not one this version runs","kind":null,"variants":[],"notes":[],"suggestions":["https://huggingface.co/a/b"]}"""
    const val SEVERAL = """{"url":"https://x","id":"b","name":"many","supported":false,"code":"MESH-E-CHOOSE","reason":"several",
        "variants":[{"file":"a.gguf","size_bytes":10,"default":true},{"file":"b.gguf","size_bytes":20}]}"""
    const val EMBEDDING = """{"url":"https://x","id":"e","name":"MiniLM","supported":true,"checked":true,"kind":"embedding","variants":[]}"""
    const val INSTALLED = """{"id":"hf-qwen3","name":"Qwen3 0.6B","kind":"chat","capabilities":{"text":true,"tools":true,"thinking":true},
        "context_length":40960,"size_bytes":410000000,"version":"v1","link":{"url":"$URL","publisher":"hf","repo":"unsloth/Qwen3-0.6B-GGUF","page":"$URL","file":"q4.gguf"}}"""
}

/** A runtime that installs from links; an install waits for [release]. */
private class Linking : MeshClient by FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1) {
    var here = listOf<InstalledModel>()
    var asked: EnsureOptions? = null
    var fails: Throwable? = null
    val release = CompletableDeferred<Unit>()
    val other = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
    override suspend fun installed() = here
    override fun events(): Flow<RuntimeEvent> = other.onSubscription { emit(RuntimeEvent.Installed(here)) }
    override fun linkedEntry(model: String) =
        if (model == "hf-qwen3") LinkReport.installedEntry(Json.parseToJsonElement(LinkReports.INSTALLED) as JsonObject) else null
    override suspend fun remove(model: String): Long { here = here.filter { it.model != model }; return 1 }
    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow {
        asked = options
        emit(EnsureEvent.Progress("fetch", 1, 2))
        release.await()
        fails?.let { throw it }
        here = here + InstalledModel(model, "v1", 410_000_000, false)
        emit(EnsureEvent.Ready(model, "v1", 1, false, "fake"))
    }
}

class ModelLinkTest {
    private val good = LinkReport.parse(LinkReports.GOOD)
    private val ask = LinkAsk(LinkReports.URL, "q4.gguf")

    @Test
    fun aPastedAddressNeedsNoScheme() {
        assertEquals("https://github.com/a/b", LinkAsk.of("  github.com/a/b\n").url)
        assertEquals("https://github.com/a/b", LinkAsk.of("<https://github.com/a/b>").url)
        assertEquals("a note", LinkAsk.of("a note").url)
    }

    @Test
    fun aReportBecomesAnEntry() {
        assertNull(good.refusal())
        val e = good.entry(ask)
        assertEquals("hf-qwen3", e.model)
        assertEquals("Hugging Face", e.sourceName)
        assertEquals("apache-2.0", e.license?.id)
        assertTrue(e.supports("llm_chat"))
        assertTrue("tools" in e.capabilities && "vision" !in e.capabilities)
        assertEquals(LinkReports.URL, e.link?.url)
        val w = good.warnings()
        assertEquals("Its page asks for credit.", w.first())
        assertEquals(2, w.size) // and the disk space
    }

    @Test
    fun whatCannotBeUsedSaysWhy() {
        assertEquals(
            "This model is not supported: model_type 'bart' is not one this version runs.", LinkReport.parse(LinkReports.BAD).refusal(),
        )
        assertTrue("no use" in LinkReport.parse(LinkReports.EMBEDDING).refusal()!!)
        assertTrue("not a link" in LinkErrors.describe(CavsMeshException("invalid_request", "invalid: 'nota' is not a link")))
        assertTrue("private" in LinkErrors.describe(CavsMeshException("MESH-E-SOURCE-DENIED", "unsupported: MESH-E-SOURCE-DENIED: no")))
        val page = LinkErrors.describe(CavsMeshException("MESH-E-UNSUPPORTED", "unsupported: MESH-E-UNSUPPORTED: it is a web page"))
        assertEquals("This link is not supported: it is a web page.", page)
    }

    @Test
    fun theLinkIsCheckedBeforeItIsOffered() = runTest {
        val asked = mutableListOf<LinkAsk>()
        val adder = LinkAdder(backgroundScope) { a ->
            asked += a
            LinkReport.parse(when { a.file != null -> LinkReports.GOOD; "bart" in a.url -> LinkReports.BAD; else -> LinkReports.SEVERAL })
        }
        adder.check("huggingface.co/x/many")
        assertIs<LinkAdder.State.Choosing>(adder.state.first { it !is LinkAdder.State.Checking })
        adder.choose("b.gguf")
        assertIs<LinkAdder.State.Ready>(adder.state.first { it !is LinkAdder.State.Checking })
        assertEquals("b.gguf", asked.last().file)
        adder.others()
        assertIs<LinkAdder.State.Choosing>(adder.state.value)
        adder.edit()
        adder.check("huggingface.co/x/bart")
        val refused = assertIs<LinkAdder.State.Refused>(adder.state.first { it !is LinkAdder.State.Checking })
        assertEquals(1, refused.suggestions.size)
    }

    @Test
    fun aLinkInstallsAndIsAModelLikeTheOthersUntilRemoved() = runTest {
        val runtime = Linking()
        val app = TestApp(backgroundScope, runtime = { runtime }).start()
        app.models.addFromLink(good.entry(ask))
        app.models.status.first { it["hf-qwen3"] is ModelStatus.Downloading }
        // kept with its link, to go on after a restart
        assertEquals(LinkReports.URL, app.settings.settings.value.linkedModels.single().link?.url)
        assertTrue("hf-qwen3" in app.settings.settings.value.pendingInstalls)
        assertTrue(LinkReports.URL in runtime.asked!!.engineArgs.getValue(EnsureArgs.LINK))
        runtime.release.complete(Unit)
        app.models.status.first { it["hf-qwen3"] is ModelStatus.Installed }
        val e = assertNotNull(app.catalog.entry("hf-qwen3"))
        assertTrue(!e.leftover)
        assertEquals("apache-2.0", e.license?.id)

        app.models.delete(e)
        app.models.refresh()
        assertNull(app.catalog.entry("hf-qwen3"))
        assertTrue(app.settings.settings.value.linkedModels.isEmpty())
    }

    @Test
    fun aCancelledOneIsForgottenAndAFailedOneStays() = runTest {
        val runtime = Linking()
        val app = TestApp(backgroundScope, runtime = { runtime }).start()
        app.models.addFromLink(good.entry(ask))
        app.models.status.first { it["hf-qwen3"] is ModelStatus.Downloading }
        app.models.cancel(app.catalog.entry("hf-qwen3")!!)
        app.catalog.catalog.first { c -> c.models.none { it.id == "hf-qwen3" } }

        runtime.fails = CavsMeshException("MESH-E-UNSUPPORTED", "it does not load")
        runtime.release.complete(Unit)
        app.models.addFromLink(good.entry(ask))
        app.models.status.first { it["hf-qwen3"] is ModelStatus.Failed }
        app.models.refresh()
        assertNotNull(app.catalog.entry("hf-qwen3"))
    }

    @Test
    fun oneAddedInCavCodeIsListedToo() = runTest {
        val runtime = Linking().apply { here = listOf(InstalledModel("hf-qwen3", "v1", 410_000_000, false)) }
        val app = TestApp(backgroundScope, runtime = { runtime }).start()
        app.models.status.first { it["hf-qwen3"] is ModelStatus.Installed }
        assertEquals("Qwen3 0.6B", app.catalog.entry("hf-qwen3")?.displayName)
        assertTrue(!app.catalog.entry("hf-qwen3")!!.leftover)
    }
}
