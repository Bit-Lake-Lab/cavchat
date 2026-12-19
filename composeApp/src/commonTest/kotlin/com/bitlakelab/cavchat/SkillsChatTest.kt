package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.feature.agent.AgentToolbox
import com.bitlakelab.cavchat.feature.agent.SkillPrompts
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.feature.chat.ChatFeatures
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.feature.chat.MessageRole
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.NoJsEngine
import com.bitlakelab.cavchat.platform.PlatformActions
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.Part
import com.bitlakelab.cavs.mesh.Role
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HASH_MD = "---\nname: calculate-hash\ndescription: Calculate the hash of a given text.\n---\n\n# Calculate hash\n\nCall run_js with data {text}."
private const val STORY_MD = "---\nname: storyteller\ndescription: Tells a bedtime story.\n---\nWrite a calm story of five sentences."

private fun skillFiles(path: String): ByteArray = when (path) {
    "files/skills/index.json" -> """{"skills":[{"name":"calculate-hash","files":["SKILL.md","scripts/index.html"]},{"name":"storyteller","files":["SKILL.md"]}]}"""
    "files/skills/calculate-hash/SKILL.md" -> HASH_MD
    "files/skills/storyteller/SKILL.md" -> STORY_MD
    else -> "<html></html>"
}.encodeToByteArray()

/** The fake runtime, keeping every chat request it got. */
private class Recording(private val inner: FakeMeshClient) : MeshClient by inner {
    val requests = mutableListOf<ChatRequest>()
    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> {
        requests += request
        return inner.chatStream(model, request)
    }
}

/** Skills in the chat: the tool loop for models that call tools, a skill picked with / for any model. */
@OptIn(ExperimentalCoroutinesApi::class)
class SkillsChatTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val http = HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })

    private class Chat(val vm: ChatViewModel, val skills: SkillRepository, val runtime: () -> Recording)

    private suspend fun TestScope.chat(modelId: String): Chat {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var rec: Recording? = null
        val app = TestApp(backgroundScope, runtime = { _ ->
            Recording(FakeMeshClient(null, tokenDelayMs = 0, stepDelayMs = 0)).also { rec = it }
        }).start()
        val e = app.catalog.entry(modelId)!!
        app.models.acceptLicense(e)
        app.models.download(e)
        val skills = SkillRepository(app.platform, http) { skillFiles(it) }
        skills.load()
        val tools = AgentToolbox(skills, NoJsEngine, object : PlatformActions { override fun openUrl(url: String) = true }, http, app.platform.dataDir)
        val vm = ChatViewModel(
            ChatFeatures.aiChat, modelId, app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform),
            skills = skills, toolbox = tools,
        )
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }
        return Chat(vm, skills, { rec!! })
    }

    private fun ChatRequest.system() = messages.firstOrNull { it.role == Role.System }?.parts?.filterIsInstance<Part.Text>()?.joinToString { it.text }.orEmpty()

    @Test
    fun aModelThatCallsToolsRunsTheToolLoopWithTheEnabledSkills() = runTest {
        val c = chat("vision")
        c.vm.send("load the skill calculate-hash")
        c.vm.busy.first { !it }
        val msgs = c.vm.conversation.value.messages
        assertEquals(listOf(MessageRole.User, MessageRole.Assistant, MessageRole.Tool, MessageRole.Assistant), msgs.map { it.role })
        assertEquals("load_skill", msgs[1].toolCalls.single().name)
        assertEquals("load_skill", msgs[2].toolName)
        assertTrue(msgs[3].text.startsWith("Done:"), msgs[3].text)
        // the tools and the skills' list went with every request
        val first = c.runtime().requests.first()
        assertEquals(listOf("load_skill", "run_js", "run_intent"), first.tools.map { it.name })
        assertTrue(first.system().contains("- calculate-hash: Calculate the hash of a given text."), first.system())
    }

    @Test
    fun noSkillsOnMeansAPlainChat() = runTest {
        val c = chat("vision")
        c.skills.setEnabled("calculate-hash", false)
        c.skills.setEnabled("storyteller", false)
        c.vm.send("load the skill calculate-hash")
        c.vm.busy.first { !it }
        assertEquals(listOf(MessageRole.User, MessageRole.Assistant), c.vm.conversation.value.messages.map { it.role })
        assertTrue(c.runtime().requests.single().tools.isEmpty())
    }

    @Test
    fun aSkillPickedWithSlashGoesWithItsInstructionsForAnyModel() = runTest {
        val c = chat("chat") // text only, no tools
        val story = c.skills.find("storyteller")!!
        val hash = c.skills.find("calculate-hash")!!
        val entry = c.vm.host.selected.value!!
        // a skill with scripts needs a model that calls tools
        assertFalse(c.vm.canUse(hash, entry))
        assertTrue(c.vm.canUse(story, entry))

        c.vm.pickSkill(story)
        c.vm.send("A story about a fox")
        c.vm.busy.first { !it }
        assertNull(c.vm.pickedSkill.value, "the pick is for one message")
        val user = c.vm.conversation.value.messages.first()
        assertEquals("storyteller", user.skill)
        val req = c.runtime().requests.single()
        assertTrue(req.tools.isEmpty())
        assertTrue(req.system().contains(SkillPrompts.picked(story, tools = false)), req.system())

        // regenerating keeps the skill
        c.vm.regenerate()
        c.vm.busy.first { !it }
        assertTrue(c.runtime().requests.last().system().contains("Write a calm story"))
    }

    @Test
    fun skillsAreAddedFromTheirFilesAndChecked() = runTest {
        val platform = TestPlatform()
        val skills = SkillRepository(platform, http) { skillFiles(it) }
        skills.load()
        val md = "---\nname: haiku\ndescription: Writes haiku.\n---\nThree lines: 5, 7, 5.".encodeToByteArray()
        // the folder holding SKILL.md is the skill, whatever is above it
        val added = skills.addFromFiles(
            mapOf("my-skills/haiku/SKILL.md" to md, "my-skills/haiku/assets/notes.txt" to "x".encodeToByteArray(), "my-skills/README.md" to byteArrayOf(1)),
            "haiku.zip",
        ).getOrThrow()
        assertEquals("haiku", added.name)
        assertEquals(listOf("SKILL.md", "assets/notes.txt"), added.files)
        assertFalse(added.needsTools)
        assertEquals("haiku.zip", added.url)
        assertNotNull(skills.find("haiku"))
        assertTrue(Files.exists(Files.join(skills.dir(added), "assets/notes.txt")))
        // kept across starts
        val again = SkillRepository(platform, http) { skillFiles(it) }
        again.load()
        assertNotNull(again.find("haiku"))

        assertTrue(skills.addFromFiles(mapOf("notes.txt" to md), "x").exceptionOrNull()!!.message!!.contains("no SKILL.md"))
        assertTrue(skills.addFromFiles(mapOf("SKILL.md" to "no front matter".encodeToByteArray()), "x").isFailure)
        assertTrue(skills.addFromFiles(mapOf("SKILL.md" to HASH_MD.encodeToByteArray()), "x").exceptionOrNull()!!.message!!.contains("built-in"))
        assertTrue(skills.addFromFiles(mapOf("SKILL.md" to "---\nname: bad name!\ndescription: d\n---\nx".encodeToByteArray()), "x").isFailure)
        // paths that would leave the skill's folder are dropped
        val sneaky = skills.addFromFiles(mapOf("SKILL.md" to md, "../evil.txt" to byteArrayOf(1), ".hidden" to byteArrayOf(1)), "x").getOrThrow()
        assertEquals(listOf("SKILL.md"), sneaky.files)

        skills.remove("haiku")
        assertNull(skills.find("haiku"))
        assertTrue(skills.find("calculate-hash")!!.needsTools)
    }
}
