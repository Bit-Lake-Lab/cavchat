package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.engine.EnsureArgs
import com.bitlakelab.cavchat.engine.InstallErrors
import com.bitlakelab.cavchat.engine.InstallFailure
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.serve.LaunchedServe
import com.bitlakelab.cavchat.engine.serve.MeshBinary
import com.bitlakelab.cavchat.engine.serve.ServeLauncher
import com.bitlakelab.cavchat.engine.serve.ServeLocator
import com.bitlakelab.cavchat.engine.serve.ServeMeshClient
import com.bitlakelab.cavchat.engine.serve.serveHttpClient
import com.bitlakelab.cavchat.media.Wav
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.cavs.mesh.ToolCall
import com.bitlakelab.cavs.mesh.ToolSpec
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ServeMeshClientTest {
    private val folder = Files.createTempDirectory("cavchat-runtime").toFile()
    private val http = serveHttpClient()
    private val serve = FakeServe().also { it.writeState(folder) }
    private val noLaunch = object : ServeLauncher {
        override fun launch(binary: File, args: List<String>, log: File): LaunchedServe = error("no serve should start")
        override fun stop(pid: Long) {}
    }
    private val locator = ServeLocator(folder, { MeshBinary(File("/x"), "0.7.0", 1) }, http, noLaunch, startTimeout = 2.seconds, poll = 20.milliseconds, log = {})
    private val client = ServeMeshClient(locator, http, pollEvery = 50.milliseconds, upgradeEvery = 10.seconds, reconnectDelay = 50.milliseconds)

    @AfterTest
    fun tearDown() {
        serve.close()
        folder.deleteRecursively()
    }

    private fun lastTo(path: String) = serve.requests.last { it.path == path }

    @Test
    fun catalogAndInstalledModels() = runBlocking {
        serve.catalog = """{"signing_key":"k","models":[{"id":"gemma-4-e4b-it","ref":"gemma-4-e4b-it@v2","name":"Gemma 4 E4B","kind":"chat",
            "capabilities":{"vision":true},"size_bytes":42,"installed":true,"installed_version":"v1","update_available":true}],"offline":false}"""
        val text = client.hubCatalog()
        // read as the unified catalog even when the hub's file does not say its version
        val c = parseCatalog(text)
        assertEquals(4, c.version)
        assertEquals("gemma-4-e4b-it", c.models.single().model)
        assertEquals("Bearer ${serve.token}", lastTo("/v1/catalog").auth)
        val remote = client.catalog().single()
        assertEquals("gemma-4-e4b-it", remote.name)
        assertEquals("v1", remote.version)
        assertEquals(42, remote.bytes)

        serve.models = listOf(serve.installedModel("gemma-4-e4b-it", "v1", 4_300))
        val i = client.installed().single()
        assertEquals("gemma-4-e4b-it", i.model)
        assertEquals("v1", i.manifestId)
        assertEquals(4_300, i.bytesOnDisk)
    }

    @Test
    fun aPullReportsItsProgressThenIsReady() = runBlocking {
        serve.pullEvents = listOf(
            "progress" to """{"phase":"resolving","bytes_done":0,"bytes_total":0}""",
            "progress" to """{"phase":"downloading","bytes_done":50,"bytes_total":100}""",
            "progress" to """{"phase":"downloading","bytes_done":100,"bytes_total":100}""",
            "progress" to """{"phase":"verifying","bytes_done":100,"bytes_total":100}""",
            "progress" to """{"phase":"ready","bytes_done":100,"bytes_total":100}""",
            "done" to """{"model":"qwen3.5-4b","version":"v1"}""",
        )
        val events = client.ensure("qwen3.5-4b").toList()
        assertEquals("""{"model":"qwen3.5-4b"}""", lastTo("/v1/models/pull").text)
        val phases = events.filterIsInstance<EnsureEvent.Progress>().map { it.phase }
        assertEquals(listOf("resolve", "fetch", "fetch", "verify", "materialize"), phases)
        val ready = events.last() as EnsureEvent.Ready
        assertEquals("qwen3.5-4b", ready.model)
        assertEquals("v1", ready.manifestId)
    }

    @Test
    fun convertingAgainPullsTheVersionInstalledWithProgress() = runBlocking {
        serve.models = listOf(serve.installedModel("qwen3.5-4b"))
        serve.pullEvents = listOf(
            "progress" to """{"phase":"converting","bytes_done":10,"bytes_total":100}""",
            "progress" to """{"phase":"converting","bytes_done":100,"bytes_total":100}""",
            "done" to """{"model":"qwen3.5-4b","version":"v1"}""",
        )
        val events = client.ensure("qwen3.5-4b", EnsureOptions(engineArgs = mapOf(EnsureArgs.RECONVERT to "1"))).toList()
        assertEquals("""{"model":"qwen3.5-4b","reconvert":true}""", lastTo("/v1/models/pull").text)
        assertEquals(listOf("convert", "convert"), events.filterIsInstance<EnsureEvent.Progress>().map { it.phase })
        assertEquals("v1", (events.last() as EnsureEvent.Ready).manifestId)

        // a quantizing conversion downloads its version's sources again first: both steps show
        serve.pullEvents = listOf(
            "progress" to """{"phase":"downloading","bytes_done":50,"bytes_total":100}""",
            "progress" to """{"phase":"converting","bytes_done":100,"bytes_total":100}""",
            "done" to """{"model":"qwen3.5-4b","version":"v1"}""",
        )
        val quantizing = client.ensure("qwen3.5-4b", EnsureOptions(engineArgs = mapOf(EnsureArgs.RECONVERT to "1"))).toList()
        assertEquals(listOf("fetch", "convert"), quantizing.filterIsInstance<EnsureEvent.Progress>().map { it.phase })
        assertEquals("v1", (quantizing.last() as EnsureEvent.Ready).manifestId)

        // an update installs the catalog's version, converted as it installs: a plain pull
        serve.pullEvents = listOf("done" to """{"model":"qwen3.5-4b","version":"v2"}""")
        client.ensure("qwen3.5-4b", EnsureOptions(engineArgs = mapOf(EnsureArgs.UPDATE to "1", EnsureArgs.RECONVERT to "1"))).toList()
        assertEquals("""{"model":"qwen3.5-4b"}""", lastTo("/v1/models/pull").text)
    }

    @Test
    fun anInstalledModelIsReadyWithoutAPullUnlessUpdated() = runBlocking {
        serve.models = listOf(serve.installedModel("qwen3.5-4b"))
        assertIs<EnsureEvent.Ready>(client.ensure("qwen3.5-4b").toList().single())
        assertTrue(serve.requests.none { it.path == "/v1/models/pull" })
        serve.pullEvents = listOf("done" to """{"model":"qwen3.5-4b","version":"v2"}""")
        val r = client.ensure("qwen3.5-4b", EnsureOptions(engineArgs = mapOf(EnsureArgs.UPDATE to "1"))).toList().last() as EnsureEvent.Ready
        assertEquals("v2", r.manifestId)
    }

    @Test
    fun cancellingADownloadDeletesTheModel() = runBlocking {
        serve.pullStepMs = 200
        serve.pullEvents = (1..20).map { "progress" to """{"phase":"downloading","bytes_done":$it,"bytes_total":20}""" }
        client.ensure("big").filterIsInstance<EnsureEvent.Progress>().first()
        withTimeout(5_000) { while (serve.requests.none { it.method == "DELETE" }) delay(20) }
        assertEquals("/v1/models/big", serve.requests.last { it.method == "DELETE" }.path)
    }

    @Test
    fun aFailedPullSaysWhy() = runBlocking {
        serve.pullEvents = listOf("error" to """{"code":"source_unreachable","message":"the hub does not answer"}""")
        val e = assertFailsWith<InstallFailure> { client.ensure("m").toList() }
        assertEquals("source_unreachable", e.code)
        assertEquals("the hub does not answer", e.message)
    }

    @Test
    fun removalIsForEveryApp() = runBlocking {
        serve.models = listOf(serve.installedModel("m", size = 777))
        assertEquals(777, client.remove("m"))
        assertEquals("DELETE", lastTo("/v1/models/m").method)
    }

    @Test
    fun chatStreamsTextThoughtsAndCalls() = runBlocking {
        serve.chatChunks = listOf(
            """{"choices":[{"index":0,"delta":{"reasoning_content":"Thinking"}}]}""",
            """{"choices":[{"index":0,"delta":{"content":"Hello"}}]}""",
            """{"choices":[{"index":0,"delta":{"content":" there"}}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"get_weather","arguments":"{\"ci"}}]}}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"ty\":\"Madrid\"}"}}]}}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":5,"prompt_tokens_details":{"cached_tokens":8}}}""",
        )
        val png = byteArrayOf(1, 2, 3)
        val wav = Wav.silence(100)
        val request = ChatRequest(
            messages = listOf(
                ChatMessage.system("Be brief."),
                ChatMessage(Role.User, listOf(Part.Image(png, "image/png"), Part.Audio(wav), Part.Text("What is this?"))),
                ChatMessage(Role.Assistant, listOf(Part.Text("")), toolCalls = listOf(ToolCall("c0", "look", "{}"))),
                ChatMessage.tool("c0", "a cat"),
            ),
            tools = listOf(ToolSpec("get_weather", "The weather", """{"type":"object","properties":{"city":{"type":"string"}}}""")),
            temperature = 0.5f, topK = 20, maxTokens = 64, reasoning = true,
            repetitionPenalty = 1.05f, repeatLastN = 64, reasoningBudget = 512,
        )
        val events = client.chatStream("gemma-4-e4b-it", request).toList()
        assertEquals("Hello there", events.filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text })
        val r = (events.last() as ChatEvent.Done).response
        assertEquals("Hello there", r.text)
        assertEquals("Thinking", r.reasoning)
        assertEquals("tool_calls", r.finishReason)
        assertEquals(ToolCall("call_1", "get_weather", """{"city":"Madrid"}"""), r.toolCalls.single())
        assertEquals(12, r.promptTokens)
        assertEquals(5, r.completionTokens)
        assertEquals(8, r.timings.reusedTokens)

        val sent = lastTo("/v1/chat/completions").json
        assertEquals("gemma-4-e4b-it", sent["model"]!!.jsonPrimitive.content)
        assertEquals(true, sent["stream"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(20, sent["top_k"]!!.jsonPrimitive.content.toInt())
        assertEquals(64, sent["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals(1.05f, sent["repetition_penalty"]!!.jsonPrimitive.content.toFloat())
        assertEquals(64, sent["repeat_last_n"]!!.jsonPrimitive.content.toInt())
        // a penalty left out is the catalog entry's, which serve applies
        assertEquals(null, sent["presence_penalty"])
        assertEquals(null, sent["frequency_penalty"])
        assertEquals(512, sent["reasoning_budget"]!!.jsonPrimitive.content.toInt())
        assertEquals("true", sent["chat_template_kwargs"]!!.jsonObject["enable_thinking"]!!.jsonPrimitive.content)
        val messages = sent["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "tool"), messages.map { it["role"]!!.jsonPrimitive.content })
        assertEquals("Be brief.", messages[0]["content"]!!.jsonPrimitive.content)
        val parts = messages[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("image_url", "input_audio", "text"), parts.map { it["type"]!!.jsonPrimitive.content })
        assertEquals("data:image/png;base64," + Base64.encode(png), parts[0]["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals(Base64.encode(wav), parts[1]["input_audio"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals("wav", parts[1]["input_audio"]!!.jsonObject["format"]!!.jsonPrimitive.content)
        assertEquals("look", messages[2]["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("c0", messages[3]["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("object", sent["tools"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun errorsKeepServesCodes() = runBlocking {
        serve.chatError = 400 to """{"error":{"message":"this model does not take audio","type":"invalid_request_error","code":"invalid_request","param":"messages"}}"""
        val unsupported = assertFailsWith<CavsMeshException> { client.chat("m", ChatRequest(listOf(ChatMessage.user("hi")))) }
        assertEquals("MESH-E-UNSUPPORTED", unsupported.code)
        assertEquals("this model does not take audio", unsupported.message)
        serve.chatError = 404 to """{"error":{"message":"m is not installed","type":"invalid_request_error","code":"model_not_installed"}}"""
        assertEquals("model_not_installed", assertFailsWith<CavsMeshException> { client.chat("m", ChatRequest(listOf(ChatMessage.user("hi")))) }.code)
        serve.chatError = 400 to """{"error":{"message":"too long","type":"invalid_request_error","code":"context_length_exceeded"}}"""
        assertEquals("context_length_exceeded", assertFailsWith<CavsMeshException> { client.chat("m", ChatRequest(listOf(ChatMessage.user("hi")))) }.code)
        // a copy older than its entry's importer_min does not load until it is converted again
        serve.chatError = 409 to """{"error":{"code":"MESH-E-RECONVERT","type":"invalid_request_error","message":"m was converted by importer 1; it needs 2: pull it with `reconvert` first"}}"""
        assertEquals(InstallErrors.RECONVERT, assertFailsWith<CavsMeshException> { client.chat("m", ChatRequest(listOf(ChatMessage.user("hi")))) }.code)
    }

    @Test
    fun dictationAndReadAloud() = runBlocking {
        serve.transcription = """{"text":" Hola mundo ","segments":[{"start":0.0,"end":1.5,"text":" Hola mundo"}]}"""
        val wav = Wav.silence(200)
        val t = client.transcribe("parakeet-tdt-0.6b-v3", wav, language = "es-ES", timestamps = true)
        assertEquals("Hola mundo", t.text)
        assertEquals(1500, t.segments.single().endMs)
        val form = lastTo("/v1/audio/transcriptions")
        assertTrue(form.contentType!!.startsWith("multipart/form-data"))
        val body = form.body.decodeToString(throwOnInvalidSequence = false)
        assertTrue(Regex("name=\"?model\"?").containsMatchIn(body) && "parakeet-tdt-0.6b-v3" in body)
        assertTrue(Regex("name=\"?response_format\"?").containsMatchIn(body) && "verbose_json" in body)
        assertTrue(Regex("name=\"?language\"?").containsMatchIn(body) && "\r\nes\r\n" in body)
        assertTrue("filename=\"audio.wav\"" in body || "filename=audio.wav" in body)

        serve.speech = Wav.silence(300, 24_000)
        val s = client.speak("kokoro-82m", "Hello", voice = "af_heart", speed = 1.25f)
        assertEquals(24_000, s.sampleRate)
        assertEquals(serve.speech.size, s.wav.size)
        val sent = lastTo("/v1/audio/speech").json
        assertEquals("kokoro-82m", sent["model"]!!.jsonPrimitive.content)
        assertEquals("Hello", sent["input"]!!.jsonPrimitive.content)
        assertEquals("af_heart", sent["voice"]!!.jsonPrimitive.content)
        assertEquals("wav", sent["response_format"]!!.jsonPrimitive.content)
    }

    @Test
    fun eventsStartWithASnapshotAndReconnect() = runBlocking {
        serve.eventSnapshot = listOf(
            "installed" to """{"models":[{"id":"qwen3.5-4b","object":"model","version":"v1","size_bytes":9}]}""",
            "status" to """{"resident":[{"model":"qwen3.5-4b","device":"metal","memory_bytes":1}],"loading":null}""",
        )
        val got = async {
            withTimeout(10_000) {
                client.events().take(10).toList()
            }
        }
        withTimeout(5_000) { while (serve.eventConnections < 1) delay(20) }
        delay(100)
        serve.sendEvent("pull", """{"model":"gemma-4-e4b-it","phase":"downloading","bytes_done":5,"bytes_total":10}""")
        serve.sendEvent("pull_done", """{"model":"gemma-4-e4b-it","version":"v2"}""")
        serve.sendEvent("catalog", "{}")
        delay(100)
        // the link drops (serve restarted): the next connection starts with a new snapshot
        serve.dropEvents()
        val events = got.await()
        assertEquals(RuntimeEvent.Connection(true), events[0])
        val installed = assertIs<RuntimeEvent.Installed>(events[1])
        assertEquals("qwen3.5-4b", installed.models.single().model)
        assertEquals(RuntimeEvent.Status(listOf("qwen3.5-4b"), null), events[2])
        assertEquals(RuntimeEvent.Pull("gemma-4-e4b-it", "fetch", 5, 10), events[3])
        assertEquals(RuntimeEvent.PullDone("gemma-4-e4b-it", "v2"), events[4])
        assertEquals(RuntimeEvent.CatalogChanged, events[5])
        assertEquals(RuntimeEvent.Connection(false), events[6])
        assertEquals(RuntimeEvent.Connection(true), events[7])
        assertIs<RuntimeEvent.Installed>(events[8])
        assertEquals(2, serve.eventConnections)
    }

    @Test
    fun aServeWithoutEventsIsAskedWhatChanged() = runBlocking {
        serve.api = 0
        serve.writeState(folder, withApi = false)
        serve.status = """{"version":"0.6.0","loaded_model":null,"loading":null,"pulls":[]}"""
        val api0 = ServeMeshClient(
            ServeLocator(folder, { MeshBinary(File("/x"), "0.6.0", 0) }, http, noLaunch, log = {}),
            http, pollEvery = 50.milliseconds, upgradeEvery = 10.seconds, reconnectDelay = 50.milliseconds,
        )
        // each step waits for what the client saw, however long a busy machine takes to poll
        val events = java.util.concurrent.CopyOnWriteArrayList<RuntimeEvent>()
        val listening = launch { api0.events().collect { events += it } }
        suspend fun until(ok: (List<RuntimeEvent>) -> Boolean) = withTimeout(30_000) { while (!ok(events)) delay(20) }
        until { l -> l.any { it is RuntimeEvent.Status } }
        serve.status = """{"version":"0.6.0","loaded_model":null,"loading":null,"pulls":[{"model":"m","phase":"downloading","bytes_done":1,"bytes_total":4}]}"""
        until { l -> l.any { it is RuntimeEvent.Pull } }
        serve.models = listOf(serve.installedModel("m"))
        serve.status = """{"version":"0.6.0","loaded_model":"m","loading":null,"pulls":[]}"""
        until { l ->
            l.any { it is RuntimeEvent.Installed && it.models.singleOrNull()?.model == "m" } &&
                (l.any { it is RuntimeEvent.Status && it.resident == listOf("m") } || l.any { it is RuntimeEvent.PullDone })
        }
        listening.cancel()
        assertEquals(RuntimeEvent.Connection(true), events[0])
        assertEquals(RuntimeEvent.Installed(emptyList()), events[1])
        assertEquals(RuntimeEvent.Status(emptyList(), null), events[2])
        assertEquals(RuntimeEvent.Pull("m", "fetch", 1, 4), events[3])
        val rest = events.drop(4)
        assertTrue(rest.any { it is RuntimeEvent.Installed && it.models.single().model == "m" }, rest.toString())
        assertTrue(rest.any { it is RuntimeEvent.Status && it.resident == listOf("m") } || rest.any { it is RuntimeEvent.PullDone }, rest.toString())
        assertNull(serve.requests.firstOrNull { it.path == "/v1/events" })
    }

    @Test
    fun aServeThatStoppedIsFoundAgain() = runBlocking {
        serve.models = listOf(serve.installedModel("m"))
        assertEquals(1, client.installed().size)
        // serve exited when idle, and another one is running now
        val next = FakeServe(token = "other")
        try {
            next.models = listOf(next.installedModel("m"), next.installedModel("n"))
            serve.close()
            next.writeState(folder)
            assertEquals(2, client.installed().size)
        } finally {
            next.close()
        }
    }
}
