package com.bitlakelab.iagallery

import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.Role
import com.bitlakelab.cavs.mesh.Timings
import com.bitlakelab.cavs.mesh.ToolCall
import com.bitlakelab.iagallery.engine.DemoMeshClient
import com.bitlakelab.iagallery.engine.MeshClient
import com.bitlakelab.iagallery.engine.RuntimeSupport
import com.bitlakelab.iagallery.feature.agent.AgentToolbox
import com.bitlakelab.iagallery.feature.agent.MoodLog
import com.bitlakelab.iagallery.feature.agent.Sha1
import com.bitlakelab.iagallery.feature.agent.SkillRepository
import com.bitlakelab.iagallery.feature.agent.parseSkillMd
import com.bitlakelab.iagallery.feature.chat.ConversationStore
import com.bitlakelab.iagallery.feature.chat.MessageRole
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.NoJsEngine
import com.bitlakelab.iagallery.platform.PlatformActions
import com.bitlakelab.iagallery.ui.agent.AgentViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val HASH_SKILL = "---\nname: calculate-hash\ndescription: Calculate the hash of a given text.\n---\n\n# Calculate hash\n\nCall run_js with data {text}."
private const val MOOD_SKILL = "---\nname: mood-tracker\ndescription: Logs moods.\n---\nCall run_js with data {action: log_mood, score, comment}."
private const val QR_SKILL = "---\nname: qr-code\ndescription: Generates a QR code.\n---\nUse run_js."

private fun resources(path: String): ByteArray = when (path) {
    "files/skills/index.json" -> """{"skills":[{"name":"calculate-hash","files":["SKILL.md","scripts/index.html"]},{"name":"qr-code","files":["SKILL.md","scripts/index.html"]},{"name":"mood-tracker","files":["SKILL.md","scripts/index.html"]}]}"""
    "files/skills/calculate-hash/SKILL.md" -> HASH_SKILL
    "files/skills/qr-code/SKILL.md" -> QR_SKILL
    "files/skills/mood-tracker/SKILL.md" -> MOOD_SKILL
    else -> "<html></html>"
}.encodeToByteArray()

private class RecordingActions : PlatformActions {
    val opened = mutableListOf<String>()
    override fun openUrl(url: String): Boolean { opened += url; return true }
}

private fun response(text: String, calls: List<ToolCall> = emptyList()) = ChatResponse(
    text = text, reasoning = null, toolCalls = calls, finishReason = if (calls.isEmpty()) "stop" else "tool_calls",
    promptTokens = 10, completionTokens = 5, timings = Timings(0, 1, 1, 1, 10.0, 10.0, 0), engine = "native", device = "cpu", rawJson = "{}",
)

/** A runtime that answers with the given responses in turn, and keeps the requests. */
private class Scripted(private val answers: List<ChatResponse>, private val demo: DemoMeshClient = DemoMeshClient(null, 1, 1)) : MeshClient by demo {
    override val kind = "mesh"
    val requests = mutableListOf<ChatRequest>()
    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> {
        requests += request
        val a = answers[(requests.size - 1).coerceAtMost(answers.lastIndex)]
        return if (a.text.isEmpty()) flowOf(ChatEvent.Done(a)) else flowOf(ChatEvent.Delta(a.text), ChatEvent.Done(a))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AgentTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val http = HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })

    @Test
    fun parsesSkillFiles() {
        val md = assertNotNull(parseSkillMd(HASH_SKILL))
        assertEquals("calculate-hash", md.name)
        assertEquals("Calculate the hash of a given text.", md.description)
        assertTrue(md.body.startsWith("# Calculate hash"))
        assertEquals(null, parseSkillMd("no front matter"))
    }

    @Test
    fun sha1MatchesTheScript() {
        assertEquals("2aae6c35c94fcfb415dbe95f408b9ce91ee846ed", Sha1.hex("hello world".encodeToByteArray()))
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", Sha1.hex(ByteArray(0)))
        assertEquals("84983e441c3bd26ebaae4aa1f95129e5e54670f1", Sha1.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()))
    }

    @Test
    fun toolsLoadSkillsRunNativeScriptsAndIntents() = runTest {
        val platform = TestPlatform()
        val skills = SkillRepository(platform, http) { resources(it) }
        skills.load()
        val actions = RecordingActions()
        val tools = AgentToolbox(skills, NoJsEngine, actions, http, platform.dataDir)
        assertTrue(tools.systemPrompt().contains("- calculate-hash: Calculate the hash of a given text."))
        // the skill's files are on disk for the web view
        assertTrue(Files.exists(Files.join(skills.dir(skills.find("qr-code")!!), "scripts/index.html")))

        assertTrue(tools.call("load_skill", """{"skill_name":"calculate-hash"}""").text.contains("# Calculate hash"))
        assertTrue(tools.call("load_skill", """{"skill_name":"nope"}""").text.contains("error"))
        // data given as a JSON string, or as an object
        assertTrue(tools.call("run_js", """{"skill_name":"calculate-hash","data":"{\"text\":\"hello world\"}"}""").text.contains("2aae6c35"))
        assertTrue(tools.call("run_js", """{"skill_name":"calculate-hash","data":{"text":"hello world"}}""").text.contains("2aae6c35"))
        // a skill called as if it were a tool
        assertTrue(tools.call("calculate-hash", """{"text":"hello world"}""").text.contains("2aae6c35"))
        assertTrue(tools.call("calculate_hash", """{"text":"hello world"}""").text.contains("2aae6c35"))
        // ... and when the guessed fields fail, the answer carries the instructions
        val guessed = tools.call("mood-tracker", """{"mood":8}""").text
        assertTrue(guessed.contains("Unknown action") && guessed.contains("action: log_mood"), guessed)
        // a script-only skill without a web view
        assertTrue(tools.call("run_js", """{"skill_name":"qr-code","data":"{}"}""").text.contains("web view"))

        val mail = tools.call("run_intent", """{"intent":"send_email","parameters":"{\"extra_email\":\"a@b.c\",\"extra_subject\":\"Hi there\",\"extra_text\":\"Late\"}"}""")
        assertTrue(mail.text.contains("a@b.c"))
        assertEquals("mailto:a%40b.c?subject=Hi%20there&body=Late", actions.opened.single())

        skills.setEnabled("calculate-hash", false)
        assertTrue(!tools.systemPrompt().contains("calculate-hash"))
        assertTrue(tools.call("load_skill", """{"skill_name":"calculate-hash"}""").text.contains("error"))
    }

    @Test
    fun moodLogKeepsEntries() {
        val log = MoodLog(Files.join(TestPlatform().dataDir, "mood.json"))
        assertTrue(log.handle(buildJsonObject { put("action", "log_mood"); put("score", 8); put("comment", "walk"); put("date", "2026-12-01") }).text.contains("8/10"))
        assertTrue(log.handle(buildJsonObject { put("action", "get_mood"); put("date", "2026-12-01") }).text.contains("8/10 (walk)"))
        assertTrue(log.handle(buildJsonObject { put("action", "get_history") }).text.contains("2026-12-01: 8/10"))
    }

    @Test
    fun theLoopRunsToolCallsUntilTheModelAnswers() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val runtime = Scripted(
            listOf(
                response("", listOf(ToolCall("c1", "load_skill", """{"skill_name":"calculate-hash"}"""))),
                response("", listOf(ToolCall("c2", "run_js", """{"skill_name":"calculate-hash","data":"{\"text\":\"hello world\"}"}"""))),
                response("The SHA-1 of hello world is 2aae6c35c94fcfb415dbe95f408b9ce91ee846ed."),
            ),
        )
        val catalog = """{"schema":1,"models":[{"id":"agent","displayName":"Agent","model":"agent","tasks":["llm_agent_chat"],"capabilities":["text","tools"]}]}"""
        val app = TestApp(backgroundScope, catalogJson = catalog, runtime = { runtime }).start()
        app.models.download(app.catalog.entry("agent")!!)
        val skills = SkillRepository(app.platform, http) { resources(it) }
        val vm = AgentViewModel(
            "agent", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform), null, RuntimeSupport(),
            skills, AgentToolbox(skills, NoJsEngine, RecordingActions(), http, app.platform.dataDir),
        )
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }
        vm.send("What is the hash of hello world?")
        vm.busy.first { !it }
        val roles = vm.conversation.value.messages.map { it.role }
        assertEquals(
            listOf(MessageRole.User, MessageRole.Assistant, MessageRole.Tool, MessageRole.Assistant, MessageRole.Tool, MessageRole.Assistant),
            roles,
        )
        assertTrue(vm.conversation.value.messages.last().text.contains("2aae6c35"))
        // the tools and the skill list go with every request; the tool results go back with their call ids
        assertEquals(3, runtime.requests.size)
        assertTrue(runtime.requests.all { r -> r.tools.map { it.name } == listOf("load_skill", "run_js", "run_intent") })
        assertTrue(runtime.requests[0].messages.first().role == Role.System)
        val last = runtime.requests[2].messages
        assertEquals(listOf("c1", "c2"), last.filter { it.role == Role.Tool }.map { it.toolCallId })
    }
}
