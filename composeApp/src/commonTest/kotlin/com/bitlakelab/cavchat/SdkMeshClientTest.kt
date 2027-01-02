package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.engine.EmbeddedMesh
import com.bitlakelab.cavchat.engine.ModelRefs
import com.bitlakelab.cavchat.engine.SdkMeshClient
import com.bitlakelab.cavchat.media.Wav
import com.bitlakelab.cavchat.models.ModelHost
import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatMessage
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.CpuInfo
import com.bitlakelab.cavs.mesh.CavsMeshException
import com.bitlakelab.cavs.mesh.DeviceInfo
import com.bitlakelab.cavs.mesh.EnsureEvent
import com.bitlakelab.cavs.mesh.EnsureOptions
import com.bitlakelab.cavs.mesh.InstalledModel
import com.bitlakelab.cavs.mesh.MemoryInfo
import com.bitlakelab.cavs.mesh.RemoteModel
import com.bitlakelab.cavs.mesh.Speech
import com.bitlakelab.cavs.mesh.Timings
import com.bitlakelab.cavs.mesh.Transcript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The SDK as it behaves: it installs and readies a model under the exact string `ensure` was
 * given, and any other string is "not ready here".
 */
private class KeyedSdk(val pins: MutableSet<String> = mutableSetOf()) : EmbeddedMesh {
    val ready = mutableSetOf<String>()
    val removed = mutableListOf<String>()

    /** The source's `files` objects; null is offline. */
    var files: Map<String, String>? = emptyMap()
    val reads = mutableListOf<String>()
    override val runtimeVersion = "test"

    private fun check(model: String) {
        if (model !in ready) throw CavsMeshException("MESH-E-NOT-FOUND", "not found: '$model' is not ready here; ensure() it first")
    }

    private fun response(text: String) = ChatResponse(
        text = text, reasoning = null, toolCalls = emptyList(), finishReason = "stop", promptTokens = 1, completionTokens = 1,
        timings = Timings(0, 0, 0, 0, 0.0, 0.0, 0), engine = "test", device = "cpu", rawJson = "{}",
    )

    /** The backend's catalog v5 as the runtime returns it; null: none fetched yet. */
    var sources: String? = null
    val licences = mutableMapOf<String, String>()

    override suspend fun catalog() = emptyList<RemoteModel>()
    /** How many times the catalog was read. */
    var sourcesReads = 0
    override suspend fun sourcesCatalog(): String {
        sourcesReads++
        return sources ?: throw CavsMeshException("MESH-E-SOURCE-UNREACHABLE", "MESH-E-SOURCE-UNREACHABLE: no catalog fetched yet")
    }
    override suspend fun licenseText(id: String): String? = licences[id]
    override suspend fun readTextFile(key: String): String {
        reads += key
        val f = files ?: throw CavsMeshException("MESH-E-NETWORK", "the source cannot be reached")
        return f[key] ?: throw CavsMeshException("MESH-E-NOT-FOUND", "no file '$key'")
    }
    /** Each `ensure`: the model, and whether it asked for an update. */
    val ensured = mutableListOf<Pair<String, Boolean>>()
    val engineArgs = mutableSetOf<String>()

    /** Installed models whose next `ensure` converts them again (the catalog it reads marks them). */
    val reconvertsOnEnsure = mutableSetOf<String>()

    /** A catalog model's version on the device; an update installs [catalogVersionNow]. */
    val catalogVersions = mutableMapOf<String, Long>()
    var catalogVersionNow = 2L

    override fun ensure(model: String, options: EnsureOptions): Flow<EnsureEvent> = flow {
        ensured += model to options.update
        engineArgs += options.engineArgs.keys
        if (model !in pins || options.update) emit(EnsureEvent.Progress("fetch", 1, 1))
        if (model in pins && reconvertsOnEnsure.remove(model)) emit(EnsureEvent.Progress("convert", 1, 1))
        if (options.update) {
            // a download takes a while: the screens see it under way
            kotlinx.coroutines.delay(100)
            catalogVersions[model] = catalogVersionNow
        }
        pins += model
        ready += model
        emit(EnsureEvent.Ready(model, "m", 1, false, "test", "cpu", 0))
    }
    override suspend fun installed() = pins.map { InstalledModel(it, "m", 1, it in ready, catalogVersions[it]) }
    override suspend fun remove(model: String): Long {
        removed += model
        ready -= model
        return if (pins.remove(model)) 100 else 0
    }
    override suspend fun unload(model: String) {
        ready -= model
    }
    override suspend fun chat(model: String, request: ChatRequest): ChatResponse {
        check(model)
        return response("hi from $model")
    }
    override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> = flow {
        check(model)
        emit(ChatEvent.Delta("hi"))
        emit(ChatEvent.Done(response("hi")))
    }
    override suspend fun transcribe(model: String, wav: ByteArray, language: String?, timestamps: Boolean): Transcript {
        check(model)
        return Transcript("heard", emptyList())
    }
    override suspend fun speak(model: String, text: String, voice: String?, speed: Float): Speech {
        check(model)
        return Speech(Wav.silence(10, 24_000), 24_000, emptyList())
    }
    override suspend fun resetSession(session: String) {}
    override suspend fun deviceInfo() = DeviceInfo("test", emptyList(), CpuInfo("x", 1, emptyList()), emptyList(), MemoryInfo(0, 0), "{}")
    override fun close() {}
}

private val REFS = mapOf(
    "smollm2-135m-instruct" to "smollm2-135m-instruct@v1",
    "pocket-tts-100m" to "pocket-tts-en@v1",
    "parakeet-tdt-0.6b-v3" to "parakeet-tdt-0.6b-v3@v1",
)

class SdkMeshClientTest {
    @Test
    fun everyCallUsesTheStringTheModelWasEnsuredUnder() = runTest {
        val sdk = KeyedSdk()
        val client = SdkMeshClient(sdk) { REFS }
        assertIs<EnsureEvent.Ready>(client.ensure("smollm2-135m-instruct").toList().last())
        assertEquals(setOf("smollm2-135m-instruct@v1"), sdk.pins)

        assertEquals("hi from smollm2-135m-instruct@v1", client.chat("smollm2-135m-instruct", ChatRequest(listOf(ChatMessage.user("hello")))).text)
        assertIs<ChatEvent.Done>(client.chatStream("smollm2-135m-instruct", ChatRequest(listOf(ChatMessage.user("hello")))).toList().last())

        client.ensure("pocket-tts-100m").toList()
        assertEquals(24_000, client.speak("pocket-tts-100m", "hello").sampleRate)
        client.ensure("parakeet-tdt-0.6b-v3").toList()
        assertEquals("heard", client.transcribe("parakeet-tdt-0.6b-v3", Wav.silence(100)).text)

        // installed models come back under their catalog ids
        assertEquals(setOf("smollm2-135m-instruct", "pocket-tts-100m", "parakeet-tdt-0.6b-v3"), client.installed().map { it.model }.toSet())

        client.unload("smollm2-135m-instruct")
        assertFailsWith<CavsMeshException> { client.chat("smollm2-135m-instruct", ChatRequest(listOf(ChatMessage.user("hello")))) }
    }

    @Test
    fun removalTakesEveryVersionAndTheOldBareName() = runTest {
        // installed by an earlier app version under its bare name, and once at v1
        val sdk = KeyedSdk(mutableSetOf("smollm2-135m-instruct", "smollm2-135m-instruct@v1", "gemma-3-1b-it"))
        val client = SdkMeshClient(sdk) { REFS }
        assertEquals(200, client.remove("smollm2-135m-instruct"))
        assertEquals(setOf("smollm2-135m-instruct", "smollm2-135m-instruct@v1"), sdk.removed.toSet())
        assertEquals(setOf("gemma-3-1b-it"), sdk.pins)
    }

    @Test
    fun theChatAnswersAfterADownloadAndAfterARelaunch() = runTest {
        val sdk = KeyedSdk()
        val catalog = """{"version":4,"models":[
            {"id":"smollm2-135m-instruct","ref":"smollm2-135m-instruct@v1","kind":"chat","products":["chat"],"capabilities":{"text":true}}]}"""
        val app = TestApp(backgroundScope, catalogJson = catalog, runtime = { SdkMeshClient(sdk) { REFS } }).start()
        val entry = app.catalog.entry("smollm2-135m-instruct")!!
        assertEquals(mapOf("smollm2-135m-instruct" to "smollm2-135m-instruct@v1"), ModelRefs.of(app.catalog.catalog.value.models))

        val host = ModelHost(listOf("llm_chat"), entry.id, app.models, app.catalog, app.settings, backgroundScope)
        app.models.download(entry)
        host.readiness.first { it is ModelHost.Readiness.Ready }
        val answer = app.engines.client.chatStream(entry.model, ChatRequest(listOf(ChatMessage.user("hello")))).toList().last()
        assertIs<ChatEvent.Done>(answer)

        // relaunched: the model is installed, nothing is ready until the host makes it so
        sdk.ready.clear()
        val again = TestApp(backgroundScope, catalogJson = catalog, runtime = { SdkMeshClient(sdk) { REFS } }).start()
        val host2 = ModelHost(listOf("llm_chat"), entry.id, again.models, again.catalog, again.settings, backgroundScope)
        host2.readiness.first { it is ModelHost.Readiness.Idle }
        host2.load()
        host2.readiness.first { it is ModelHost.Readiness.Ready }
        assertTrue(again.engines.client.chat(entry.model, ChatRequest(listOf(ChatMessage.user("hello")))).text.isNotEmpty())
    }

    @Test
    fun theCatalogIsReadThroughTheRuntimeAndKeptForOfflineStarts() = runTest {
        val hub = """{"version":4,"models":[
            {"id":"smollm2-135m-instruct","ref":"smollm2-135m-instruct@v1","kind":"chat","products":["chat"],"capabilities":{"text":true}},
            {"id":"pocket-tts-100m","ref":"pocket-tts-en@v1","kind":"tts","products":["chat"],"capabilities":{"speech_out":true}}]}"""
        val sdk = KeyedSdk().apply { files = mapOf("cavchat/catalog.json" to hub) }
        val app = TestApp(backgroundScope, catalogJson = EMPTY_V4, runtime = { SdkMeshClient(sdk) { REFS } }).start()
        assertIs<CatalogRepository.RefreshState.Done>(app.catalog.refresh())
        assertEquals(listOf("cavchat/catalog.json"), sdk.reads)
        assertEquals(listOf("smollm2-135m-instruct", "pocket-tts-100m"), app.catalog.catalog.value.models.map { it.id })

        // offline: the refresh fails and the copy fetched last stays, also after a restart
        sdk.files = null
        assertIs<CatalogRepository.RefreshState.Failed>(app.catalog.refresh())
        assertEquals(2, app.catalog.catalog.value.models.size)
        val restarted = CatalogRepository(app.settings, app.platform, app.engines, app.http, { EMPTY_V4 }, backgroundScope)
        restarted.load()
        assertIs<CatalogRepository.RefreshState.Failed>(restarted.refresh())
        assertEquals(listOf("smollm2-135m-instruct", "pocket-tts-100m"), restarted.catalog.value.models.map { it.id })
    }

    @Test
    fun withTheBackendsCatalogModelsComeFromTheirPublishers() = runTest {
        val sdk = KeyedSdk().apply {
            files = mapOf("cavchat/catalog.json" to EMPTY_V4)
            sources = SOURCES_CATALOG.trimEnd().removeSuffix("}") + ""","importer": 1, "offline": false}"""
            licences["qwen3-0.6b"] = "Apache License"
        }
        val client = SdkMeshClient(sdk, hasCatalog = true)
        val app = TestApp(backgroundScope, catalogJson = EMPTY_V4, runtime = { client }).start()
        assertIs<CatalogRepository.RefreshState.Done>(app.catalog.refresh())
        assertTrue(sdk.reads.isEmpty(), "the hub's catalog is not read")
        assertEquals(5, app.catalog.catalog.value.version)
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        assertEquals("Ollama", qwen.sourceName)
        val info = client.runtimeInfo()
        assertTrue(info.sources)
        assertEquals(1, info.importer)
        assertEquals("Apache License", client.licenseText("qwen3-0.6b"))
        // a catalog model is installed by its id
        app.models.download(qwen)
        app.models.status.first { it["qwen3-0.6b"] is com.bitlakelab.cavchat.models.ModelStatus.Installed }
        assertTrue("qwen3-0.6b" in sdk.pins)
    }

    @Test
    fun anInstalledModelIsLoadedAtItsVersionAndUpdatedOnlyWhenAsked() = runTest {
        // Qwen3 0.6B version 1 is on the phone; the backend's catalog has version 2
        val v2 = SOURCES_CATALOG.replaceFirst("\"version\": 1, \"retired\": false", "\"version\": 2, \"retired\": false")
            .replaceFirst("\"installed\": false, \"update_available\": false", "\"installed\": true, \"installed_version\": 1, \"update_available\": true")
        val sdk = KeyedSdk(mutableSetOf("qwen3-0.6b")).apply {
            sources = v2
            catalogVersions["qwen3-0.6b"] = 1
        }
        val client = SdkMeshClient(sdk, hasCatalog = true)
        val app = TestApp(backgroundScope, catalogJson = EMPTY_V4, runtime = { client }).start()
        assertIs<CatalogRepository.RefreshState.Done>(app.catalog.refresh())
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { (it["qwen3-0.6b"] as? com.bitlakelab.cavchat.models.ModelStatus.Installed)?.version == "v1" }
        app.models.updates.first { "qwen3-0.6b" in it }

        // the chat using it loads version 1: no update asked, nothing downloaded
        val host = ModelHost(listOf("llm_chat"), qwen.id, app.models, app.catalog, app.settings, backgroundScope)
        host.readiness.first { it is ModelHost.Readiness.Idle }
        host.load()
        host.readiness.first { it is ModelHost.Readiness.Ready }
        assertEquals(listOf("qwen3-0.6b" to false), sdk.ensured)
        assertEquals(1L, sdk.catalogVersions["qwen3-0.6b"])
        // a load is no pull: the update is still offered
        testScheduler.runCurrent()
        app.models.refresh()
        testScheduler.runCurrent()
        assertTrue("qwen3-0.6b" in app.catalog.runtimeUpdates.value)
        assertTrue("qwen3-0.6b" in app.models.updates.value)

        // Update asks the SDK for the catalog's version, and the badge goes
        app.models.update(qwen)
        app.models.status.first { (it["qwen3-0.6b"] as? com.bitlakelab.cavchat.models.ModelStatus.Installed)?.version == "v2" }
        app.models.updates.first { it.isEmpty() }
        assertTrue("qwen3-0.6b" to true in sdk.ensured)
        // the app's own marker does not reach the SDK
        assertTrue(com.bitlakelab.cavchat.engine.EnsureArgs.UPDATE !in sdk.engineArgs)
        // the open chat loads the new version once the update is done, rather than waiting on it
        host.readiness.first { it is ModelHost.Readiness.Ready }
        assertEquals("qwen3-0.6b" to false, sdk.ensured.last())
    }

    @Test
    fun aLaunchAskingForTheUpdateSendsThePromptToTheNewVersion() = runTest {
        kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        try {
            val v2 = SOURCES_CATALOG.replaceFirst("\"version\": 1, \"retired\": false", "\"version\": 2, \"retired\": false")
                .replaceFirst("\"installed\": false, \"update_available\": false", "\"installed\": true, \"installed_version\": 1, \"update_available\": true")
            val sdk = KeyedSdk(mutableSetOf("qwen3-0.6b")).apply {
                sources = v2
                catalogVersions["qwen3-0.6b"] = 1
            }
            val client = SdkMeshClient(sdk, hasCatalog = true)
            val app = TestApp(backgroundScope, catalogJson = EMPTY_V4, runtime = { client }).start()
            assertIs<CatalogRepository.RefreshState.Done>(app.catalog.refresh())
            val launch = com.bitlakelab.cavchat.LaunchRequests(
                com.bitlakelab.cavchat.LaunchOptions.fromValues(mapOf("model" to "qwen3-0.6b", "update" to "1", "prompt" to "Hi")),
            )
            val vm = com.bitlakelab.cavchat.ui.chat.ChatViewModel(
                com.bitlakelab.cavchat.feature.chat.ChatFeatures.aiChat, "qwen3-0.6b", app.engines, app.models, app.catalog, app.settings,
                com.bitlakelab.cavchat.feature.chat.ConversationStore(app.platform), launch,
            )
            vm.conversation.first { c -> c.messages.any { it.role == com.bitlakelab.cavchat.feature.chat.MessageRole.Assistant } }
            vm.busy.first { !it }
            // updated once, then loaded at version 2 for the prompt
            assertEquals(1, sdk.ensured.count { it == "qwen3-0.6b" to true })
            assertEquals(2L, sdk.catalogVersions["qwen3-0.6b"])
            assertEquals("qwen3-0.6b" to false, sdk.ensured.last())
            assertTrue(app.models.updates.value.isEmpty())
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    @Test
    fun withNoCatalogFetchedYetTheHubsIsRead() = runTest {
        val hub = """{"version":4,"models":[{"id":"smollm2-135m-instruct","ref":"smollm2-135m-instruct@v1","kind":"chat","products":["chat"],"capabilities":{"text":true}}]}"""
        val sdk = KeyedSdk().apply { files = mapOf("cavchat/catalog.json" to hub) }
        val client = SdkMeshClient(sdk, hasCatalog = true) { REFS }
        assertEquals(hub, client.hubCatalog())
        assertTrue(!client.runtimeInfo().sources)
        assertEquals(null, client.licenseText("smollm2-135m-instruct"))
        // once the backend has one, it is used
        sdk.sources = SOURCES_CATALOG
        assertEquals(SOURCES_CATALOG, client.hubCatalog())
        assertTrue(client.runtimeInfo().sources)
        // a runtime not given the catalog reads the hub's only
        assertEquals(hub, SdkMeshClient(sdk) { REFS }.hubCatalog())
    }

    @Test
    fun whichModelCatalogTheRuntimeIsGiven() {
        val built = "https://cavchat-api.bitlakelab.com/v1/models/catalog"
        assertEquals(built, com.bitlakelab.cavchat.settings.SettingsRepository.effectiveModelsCatalog("", built))
        assertEquals(null, com.bitlakelab.cavchat.settings.SettingsRepository.effectiveModelsCatalog("hub", built))
        assertEquals("/data/local/tmp/c.json", com.bitlakelab.cavchat.settings.SettingsRepository.effectiveModelsCatalog("/data/local/tmp/c.json", built))
        assertEquals(null, com.bitlakelab.cavchat.settings.SettingsRepository.effectiveModelsCatalog("", ""))
        assertEquals("hub", com.bitlakelab.cavchat.LaunchOptions.parse(listOf("--cavchat-models-catalog=hub")).modelsCatalog)
    }

    /** [SOURCES_CATALOG] as the runtime passes it on with Qwen3 0.6B installed, converted by an older importer. */
    private fun markedForReconvert(bytes: Long?) = SOURCES_CATALOG.replaceFirst(
        "\"installed\": false, \"update_available\": false",
        "\"installed\": true, \"installed_version\": 1, \"update_available\": false, \"reconvert\": true" +
            (bytes?.let { ", \"reconvert_bytes\": $it" } ?: ""),
    )

    @Test
    fun anInstalledCopyTheRuntimeNowMarksIsNotConvertedAgainWithoutAsking() = runTest {
        // the app read the catalog before; the runtime reads it now, and converting Qwen again downloads
        val sdk = KeyedSdk(mutableSetOf("qwen3-0.6b")).apply {
            sources = SOURCES_CATALOG.replaceFirst("\"installed\": false, \"update_available\": false", "\"installed\": true, \"installed_version\": 1, \"update_available\": false")
            catalogVersions["qwen3-0.6b"] = 1
        }
        val client = SdkMeshClient(sdk, hasCatalog = true)
        val app = TestApp(backgroundScope, catalogJson = EMPTY_V4, runtime = { client }).start()
        assertIs<CatalogRepository.RefreshState.Done>(app.catalog.refresh())
        val qwen = app.catalog.entry("qwen3-0.6b")!!
        app.models.status.first { it["qwen3-0.6b"] is com.bitlakelab.cavchat.models.ModelStatus.Installed }
        sdk.sources = markedForReconvert(522_640_096)

        // refused before the SDK's ensure, which would have downloaded; the app learns what it downloads
        val refused = assertFailsWith<CavsMeshException> { app.models.prepare(qwen).toList() }
        assertEquals(com.bitlakelab.cavchat.engine.InstallErrors.RECONVERT, refused.code)
        assertTrue(sdk.ensured.isEmpty())
        assertTrue(app.models.asksToReconvert(qwen))
        assertEquals(522_640_096L, app.models.reconvertBytes(qwen))

        // the user asks: the SDK converts it, without the app's own marker
        sdk.reconvertsOnEnsure += "qwen3-0.6b"
        app.models.reconvert(qwen)
        app.catalog.runtimeReconverts.first { "qwen3-0.6b" !in it }
        assertEquals(listOf("qwen3-0.6b" to false), sdk.ensured)
        assertTrue(com.bitlakelab.cavchat.engine.EnsureArgs.RECONVERT !in sdk.engineArgs)

        // marked with no count: refused too
        sdk.sources = markedForReconvert(null)
        val again = assertFailsWith<CavsMeshException> { client.ensure("qwen3-0.6b", EnsureOptions()).toList() }
        assertEquals(com.bitlakelab.cavchat.engine.InstallErrors.RECONVERT, again.code)
        // an update installs the catalog's version, converted as it installs: not refused
        client.ensure("qwen3-0.6b", EnsureOptions(update = true)).toList()
        assertEquals("qwen3-0.6b" to true, sdk.ensured.last())
    }

    @Test
    fun anInstalledCopyConvertedAgainFromWhatThePhoneHoldsGoesAheadAtItsVersion() = runTest {
        val sdk = KeyedSdk(mutableSetOf("qwen3-0.6b")).apply {
            sources = markedForReconvert(0)
            reconvertsOnEnsure += "qwen3-0.6b"
        }
        val client = SdkMeshClient(sdk, hasCatalog = true)
        val got = mutableListOf<com.bitlakelab.cavchat.engine.RuntimeEvent>()
        backgroundScope.launch { client.events().collect { got += it } }
        testScheduler.runCurrent()
        val events = client.ensure("qwen3-0.6b", EnsureOptions()).toList()
        testScheduler.runCurrent()
        assertTrue(events.any { it is EnsureEvent.Progress && it.phase == "convert" })
        assertTrue(events.last() is EnsureEvent.Ready)
        // its conversion is shown, but nothing was installed: its version and its update stay
        assertTrue(got.any { it is com.bitlakelab.cavchat.engine.RuntimeEvent.Pull && it.phase == "convert" })
        assertTrue(got.none { it is com.bitlakelab.cavchat.engine.RuntimeEvent.PullDone })
    }

    @Test
    fun aModelNotOnThePhoneInstallsWithoutReadingTheCatalogFirst() = runTest {
        val sdk = KeyedSdk().apply { sources = markedForReconvert(522_640_096) }
        val client = SdkMeshClient(sdk, hasCatalog = true)
        client.ensure("qwen3-0.6b", EnsureOptions()).toList()
        assertEquals(0, sdk.sourcesReads)
        assertEquals(listOf("qwen3-0.6b" to false), sdk.ensured)
    }
}

private const val EMPTY_V4 = """{"version":4,"models":[]}"""
