package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.LinkReports
import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.engine.LinkAsk
import com.bitlakelab.cavchat.engine.serve.BundledMesh
import com.bitlakelab.cavchat.engine.serve.MeshBinary
import com.bitlakelab.cavchat.engine.serve.ServeLocator
import com.bitlakelab.cavchat.engine.serve.ServeMeshClient
import com.bitlakelab.cavchat.engine.serve.serveHttpClient
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Models from a link over serve's HTTP. */
class ServeLinksTest {
    private val folder = Files.createTempDirectory("cavchat-links").toFile()
    private val http = serveHttpClient()
    private val serve = FakeServe().also { it.writeState(folder) }
    private val client = ServeMeshClient(ServeLocator(folder, { MeshBinary(File("/x"), "0.7.0", 1) }, http, log = {}), http)

    @AfterTest
    fun tearDown() {
        serve.close()
        folder.deleteRecursively()
    }

    @Test
    fun aLinkIsResolvedAndPulled() = runBlocking {
        serve.resolved = 200 to LinkReports.GOOD
        val ask = LinkAsk(LinkReports.URL, "q4.gguf")
        assertTrue(client.resolveLink(ask).supported)
        assertEquals(ask.json(), serve.requests.last { it.path == "/v1/models/resolve" }.json)

        serve.pullEvents = listOf("done" to """{"model":"hf-qwen3","version":"v1"}""")
        val events = client.ensure("hf-qwen3", EnsureOptions(engineArgs = mapOf(EnsureArgs.LINK to ask.json().toString()))).toList()
        assertTrue(events.last() is EnsureEvent.Ready)
        val sent = serve.requests.last { it.path == "/v1/models/pull" }.json
        assertEquals(listOf(LinkReports.URL, "q4.gguf", "hf-qwen3"), listOf("url", "file", "model").map { sent.getValue(it).jsonPrimitive.content })

        serve.models = listOf(Json.parseToJsonElement(LinkReports.INSTALLED) as JsonObject, serve.installedModel("other"))
        client.installed()
        assertEquals("Hugging Face", client.linkedEntry("hf-qwen3")?.sourceName)
        assertNull(client.linkedEntry("other"))
    }

    @Test
    fun aRefusedLinkKeepsItsCode() = runBlocking {
        serve.resolved = 403 to """{"error":{"message":"unsupported: MESH-E-SOURCE-DENIED: private","code":"MESH-E-SOURCE-DENIED"}}"""
        assertEquals("MESH-E-SOURCE-DENIED", assertFailsWith<CavsMeshException> { client.resolveLink(LinkAsk("https://x/y")) }.code)
    }

    /** With a real binary (`CAVCHAT_MESH_BIN`) and `CAVCHAT_TEST_LINK=<url>`: check, install, chat, remove. */
    @Test
    fun aRealLink() {
        val link = System.getenv("CAVCHAT_TEST_LINK")?.takeIf { it.isNotBlank() } ?: return
        val binary = BundledMesh.find() ?: return
        val own = Files.createTempDirectory("cavchat-real-link").toFile()
        val locator = ServeLocator(own, { binary }, http, requiredApi = binary.api, log = { println("serve: $it") })
        val real = ServeMeshClient(locator, http)
        try {
            runBlocking {
                assertTrue(real.runtimeInfo().links)
                val refused = real.resolveLink(LinkAsk("https://huggingface.co/facebook/bart-base"))
                println("refused: ${refused.refusal()}")
                assertNotNull(refused.refusal())
                val ask = LinkAsk.of(link)
                val report = real.resolveLink(ask)
                println("report: $report")
                assertNull(report.refusal())
                val done = real.ensure(report.id, EnsureOptions(engineArgs = mapOf(EnsureArgs.LINK to ask.json().toString()))).toList()
                println("phases: ${done.filterIsInstance<EnsureEvent.Progress>().map { it.phase }.distinct()}")
                assertTrue(done.last() is EnsureEvent.Ready)
                real.installed()
                val entry = assertNotNull(real.linkedEntry(report.id))
                println("entry: $entry")
                val answer = real.chatStream(entry.model, ChatRequest(listOf(ChatMessage.user("Say hello in one short sentence.")), maxTokens = 400)).toList().last() as ChatEvent.Done
                println("answer: ${answer.response.text}")
                assertTrue(answer.response.text.isNotBlank())
                real.remove(report.id)
                assertTrue(real.installed().none { it.model == report.id })
            }
        } finally {
            // the serve this test started, in its own folder
            runCatching { (Json.parseToJsonElement(File(own, "serve.json").readText()) as JsonObject)["pid"]!!.jsonPrimitive.content.toLong().let { ProcessHandle.of(it).ifPresent { p -> p.destroy() } } }
            Thread.sleep(500)
            own.deleteRecursively()
        }
    }
}
