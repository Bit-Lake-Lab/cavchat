package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.catalog.parseCatalog
import com.bitlakelab.cavchat.engine.RuntimeEvent
import com.bitlakelab.cavchat.engine.serve.BundledMesh
import com.bitlakelab.cavchat.engine.serve.ServeLocator
import com.bitlakelab.cavchat.engine.serve.ServeMeshClient
import com.bitlakelab.cavchat.engine.serve.SharedRuntime
import com.bitlakelab.cavchat.engine.serve.serveHttpClient
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.EnsureEvent
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Against a real `cavs-mesh serve` and hub, when `CAVCHAT_MESH_BIN` names the binary and
 * `CAVCHAT_TEST_HUB` the hub: starts serve in a folder of its own, downloads a small model, chats
 * with it, removes it and stops serve. `CAVCHAT_TEST_MODEL` picks the model (default
 * smollm2-135m-instruct). With `CAVCHAT_TEST_THINKING=1` it also asks two questions with the request
 * the chat sends with thinking on: the catalog entry's sampling and answer length, thinking asked
 * for only of a model whose entry says it can turn it on (one that always thinks says `reasoning`
 * false). It checks that each answer is finished, apart from its thoughts, with no thinking tags
 * left in either. With `CAVCHAT_TEST_TOOLS=1` it asks for a tool
 * the request offers and checks the call. With `CAVCHAT_TEST_SPEECH=1` it also reads a sentence aloud with Kokoro
 * and transcribes it with Parakeet; with `CAVCHAT_TEST_PARALLEL=1` it downloads Gemma 4 E4B and E2B
 * at once (they share files) and removes them.
 *
 * With `CAVCHAT_TEST_SOURCES=1` it does the same over catalog v5 (cavchat-cloud docs/SOURCES.md)
 * on a serve with model sources: the model is downloaded from its publisher, converted and the
 * download deleted; the licence text is read; once removed, it is installed again.
 * `CAVCHAT_TEST_CATALOG` names the catalog (default: serve's, our backend's); `CAVCHAT_TEST_HUB` is
 * then optional. `CAVCHAT_TEST_PULL_MINUTES` gives the download and conversion longer than the
 * default five minutes, for a model of several GB.
 */
class RealServeTest {
    @Test
    fun downloadChatAndRemoveOnARealServe() {
        val sources = System.getenv("CAVCHAT_TEST_SOURCES") == "1"
        val hub = System.getenv("CAVCHAT_TEST_HUB")?.takeIf { it.isNotBlank() }
        if (hub == null && !sources) return
        val binary = BundledMesh.find() ?: return
        val model = System.getenv("CAVCHAT_TEST_MODEL") ?: if (sources) "qwen3-0.6b" else "smollm2-135m-instruct"
        val folder = Files.createTempDirectory("cavchat-real-runtime").toFile()
        val catalogUrl = System.getenv("CAVCHAT_TEST_CATALOG")?.takeIf { it.isNotBlank() }
        File(folder, SharedRuntime.CONFIG_FILE).writeText(
            kotlinx.serialization.json.buildJsonObject {
                hub?.let { put("source", kotlinx.serialization.json.JsonPrimitive(it)) }
                catalogUrl?.let { put("catalog", kotlinx.serialization.json.JsonPrimitive(it)) }
            }.toString(),
        )
        val http = serveHttpClient()
        val locator = ServeLocator(folder, { binary }, http, requiredApi = binary.api, log = { println("serve: $it") })
        val client = ServeMeshClient(locator, http)
        try {
            runBlocking {
                val catalog = parseCatalog(client.hubCatalog()!!)
                println("catalog: ${catalog.models.size} models, version ${catalog.version}, serial ${catalog.serial}")
                assertTrue(catalog.models.any { it.model == model }, catalog.models.map { it.id }.toString())
                val e = locator.endpoint()
                println("serve ${e.version} API ${e.api} at ${e.url}")
                if (sources) {
                    val info = client.runtimeInfo()
                    println("runtime: $info")
                    assertTrue(info.sources)
                    assertEquals(5, catalog.version)
                    val entry = catalog.models.first { it.model == model }
                    println("$model: from ${entry.sourceName}, version ${entry.catalogVersion}, licence ${entry.license?.id}")
                    val licence = client.licenseText(model)
                    println("licence text: ${licence?.length ?: 0} chars: ${licence?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()}")
                }

                // a model of several GB needs longer than the default five minutes to download and convert
                val pullWithin = (System.getenv("CAVCHAT_TEST_PULL_MINUTES")?.toLongOrNull() ?: 5L) * 60_000L
                val events = async { withTimeout(pullWithin) { client.events().first { it is RuntimeEvent.Installed && it.models.any { m -> m.model == model } } } }
                val began = kotlin.time.TimeSource.Monotonic.markNow()
                val pulled = withTimeout(pullWithin) { client.ensure(model).toList() }
                val phases = pulled.filterIsInstance<EnsureEvent.Progress>().map { it.phase }.distinct()
                println("phases: $phases in ${began.elapsedNow()}")
                assertTrue(pulled.last() is EnsureEvent.Ready)
                if (sources) {
                    assertTrue(phases.containsAll(listOf("fetch", "verify", "convert")), phases.toString())
                    // the download is gone once converted (SOURCES.md §5, cleanup)
                    val left = File(folder, "downloads").listFiles().orEmpty().filter { it.length() > 0 }
                    assertTrue(left.isEmpty(), "downloads left: ${left.map { it.name }}")
                }
                events.await()
                assertTrue(client.installed().any { it.model == model })

                // a model checked for its thoughts or its tools may think first, spending tokens on
                // its thoughts before it answers
                val thinks = System.getenv("CAVCHAT_TEST_THINKING") == "1" || System.getenv("CAVCHAT_TEST_TOOLS") == "1"
                val hello = ChatRequest(listOf(ChatMessage.user("Say hello in one short sentence.")), maxTokens = if (thinks) 1024 else 32)
                val helloWithin = if (thinks) 300_000L else 120_000L
                val stream = withTimeout(helloWithin) { client.chatStream(model, hello).toList() }
                val done = stream.last() as ChatEvent.Done
                println("answer: ${done.response.text.trim()} (${done.response.completionTokens} tokens)")
                done.response.reasoning?.takeIf { it.isNotBlank() }?.let { println("first thoughts: ${it.trim().take(160)}") }
                assertTrue(done.response.text.isNotBlank())
                println("device: ${client.deviceInfo()}")

                val entry = catalog.models.first { it.model == model }
                // every question is asked and every answer checked before the test fails
                val problems = mutableListOf<String>()
                if (System.getenv("CAVCHAT_TEST_THINKING") == "1") {
                    val config = com.bitlakelab.cavchat.settings.SettingsRepository.defaultConfig(entry)
                        .copy(thinking = entry.has(com.bitlakelab.cavchat.catalog.Capability.THINKING))
                    println("thinking: ${if (config.thinking) "asked for" else "the model's own"}, up to ${config.maxTokens} tokens")
                    val questions = listOf("Write a haiku about the sea." to null, "What is 17 + 25? Answer with the number." to "42")
                    for ((question, expected) in questions) {
                        val asked = com.bitlakelab.cavchat.feature.chat.ChatRequests.request(listOf(ChatMessage.user(question)), config, session = null)
                        val reply = (withTimeout(600_000) { client.chatStream(model, asked).toList() }.last() as ChatEvent.Done).response
                        val thoughts = reply.reasoning.orEmpty().trim()
                        println("thoughts: ${thoughts.take(200).replace('\n', ' ')} … ${thoughts.takeLast(200).replace('\n', ' ')}")
                        println("answer: ${reply.text.trim().replace('\n', ' ')} (${reply.finishReason}, ${reply.completionTokens} tokens)")
                        val tags = listOf("<think>", "</think>", "<|channel|>", "<|start_think|>")
                        fun check(ok: Boolean, what: String) { if (!ok) problems += "$question: $what" }
                        check(thoughts.isNotEmpty(), "no thoughts apart from the answer")
                        check(reply.finishReason != "length", "out of tokens at ${config.maxTokens}")
                        check(reply.text.isNotBlank(), "no answer besides the thoughts")
                        check(tags.none { it in reply.text }, "thinking tags in the answer: ${reply.text}")
                        check(tags.none { it in thoughts }, "thinking tags in the thoughts")
                        expected?.let { check(it in reply.text, "no $it in: ${reply.text}") }
                    }
                }
                if (System.getenv("CAVCHAT_TEST_TOOLS") == "1") {
                    val weather = com.bitlakelab.cavs.mesh.ToolSpec(
                        "get_weather",
                        "Get the current weather in a city.",
                        """{"type": "object", "properties": {"city": {"type": "string", "description": "The city"}}, "required": ["city"]}""",
                    )
                    val asked = ChatRequest(
                        listOf(ChatMessage.user("What is the weather in Paris right now? Use the tool.")),
                        tools = listOf(weather), maxTokens = 1024,
                    )
                    val called = (withTimeout(300_000) { client.chatStream(model, asked).toList() }.last() as ChatEvent.Done).response
                    println("tool calls: ${called.toolCalls.map { it.name + " " + it.argumentsJson }}")
                    val call = called.toolCalls.singleOrNull { it.name == "get_weather" }
                    assertTrue(call != null, "no get_weather call: ${called.toolCalls} / ${called.text}")
                    val city = kotlinx.serialization.json.Json.parseToJsonElement(call.argumentsJson)
                    assertTrue("paris" in city.toString().lowercase(), call.argumentsJson)
                }
                assertTrue(problems.isEmpty(), problems.joinToString("\n"))

                client.remove(model)
                assertTrue(client.installed().none { it.model == model })

                if (sources) {
                    // installed again after its removal: fetched, converted and answering as before
                    val again = kotlin.time.TimeSource.Monotonic.markNow()
                    val repulled = withTimeout(pullWithin) { client.ensure(model).toList() }
                    println("installed again: ${repulled.filterIsInstance<EnsureEvent.Progress>().map { it.phase }.distinct()} in ${again.elapsedNow()}")
                    assertTrue(repulled.last() is EnsureEvent.Ready)
                    val answer = withTimeout(helloWithin) { client.chatStream(model, hello).toList() }.last() as ChatEvent.Done
                    println("answer again: ${answer.response.text.trim()}")
                    assertTrue(answer.response.text.isNotBlank())
                    client.remove(model)
                    assertTrue(client.installed().none { it.model == model })
                }

                if (System.getenv("CAVCHAT_TEST_SPEECH") == "1") {
                    withTimeout(600_000) { client.ensure("kokoro-82m").toList() }
                    val speech = client.speak("kokoro-82m", "The capital of France is Paris.", voice = "af_heart", speed = 1f)
                    println("speech: ${speech.wav.size} bytes at ${speech.sampleRate} Hz")
                    assertTrue(speech.wav.size > 10_000)
                    withTimeout(600_000) { client.ensure("parakeet-tdt-0.6b-v3").toList() }
                    val heard = client.transcribe("parakeet-tdt-0.6b-v3", speech.wav, language = "en", timestamps = true)
                    println("heard: ${heard.text} (${heard.segments.size} segments)")
                    assertTrue(heard.text.contains("Paris", ignoreCase = true))
                    client.remove("kokoro-82m")
                    client.remove("parakeet-tdt-0.6b-v3")
                }

                if (System.getenv("CAVCHAT_TEST_PARALLEL") == "1") {
                    val both = listOf("gemma-4-e4b-it", "gemma-4-e2b-it")
                    val started = kotlin.time.TimeSource.Monotonic.markNow()
                    val ends = both.map { m -> async { withTimeout(1_200_000) { client.ensure(m).toList().last() } } }.map { it.await() }
                    println("parallel pulls: ${ends.map { (it as EnsureEvent.Ready).model }} in ${started.elapsedNow()}")
                    assertTrue(ends.all { it is EnsureEvent.Ready })
                    val installed = client.installed().map { it.model }
                    assertTrue(installed.containsAll(both), installed.toString())
                    both.forEach { client.remove(it) }
                    assertTrue(client.installed().none { it.model in both })
                }
            }
        } finally {
            locator.known()?.pid?.let { ProcessHandle.of(it).ifPresent { p -> p.destroy() } }
            Thread.sleep(500)
            println(File(folder, SharedRuntime.LOG_FILE).takeIf { it.exists() }?.readText()?.takeLast(2000))
            folder.deleteRecursively()
        }
    }
}
