package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Os
import com.bitlakelab.cavchat.platform.Platform
import io.ktor.client.engine.mock.respond
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

class TestPlatform(
    override val totalRamBytes: Long = 8L * 1024 * 1024 * 1024,
    override val defaultSourceUrl: String = "http://127.0.0.1:8787",
    override val os: Os = Os.Desktop,
) : Platform {
    override val description = "test"
    override val isEmulator = false
    override val dataDir: String = Files.join(
        SystemTemporaryDirectory.toString(), "cavchat-test-" + Random.nextLong().toULong().toString(16),
    ).also { Files.mkdirs(it) }
}

/** The app's core wired the way Koin wires it, on the demo engine, in a scratch data dir. */
class TestApp(
    scope: kotlinx.coroutines.CoroutineScope,
    catalogJson: String = DEFAULT_CATALOG,
    ramGb: Long = 8,
    /** A runtime stand-in; without it the app runs on [FakeMeshClient]. */
    runtime: ((com.bitlakelab.cavs.mesh.MeshConfig) -> com.bitlakelab.cavchat.engine.MeshClient)? = null,
    /** Another app's platform, to start again on its data (a restart). */
    val platform: TestPlatform = TestPlatform(totalRamBytes = ramGb * 1024 * 1024 * 1024),
) {
    val settings = com.bitlakelab.cavchat.settings.SettingsRepository(platform)
    val engines = com.bitlakelab.cavchat.engine.EngineManager(
        settings, platform, scope, runtime ?: { FakeMeshClient(Files.join(platform.dataDir, "fake-installed.json")) },
    )
    val http = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { respond("", io.ktor.http.HttpStatusCode.NotFound) })
    val catalog = com.bitlakelab.cavchat.catalog.CatalogRepository(settings, platform, engines, http, { catalogJson }, scope)
    val models = com.bitlakelab.cavchat.models.ModelManager(engines, catalog, settings, platform, scope)

    suspend fun start(): TestApp { catalog.load(); models.refresh(); return this }

    companion object {
        val DEFAULT_CATALOG = """
        {"schema":1,"models":[
          {"id":"chat","displayName":"Chat","model":"chat@latest","tasks":["llm_chat","llm_prompt_lab"],"capabilities":["text","thinking"],
           "license":{"id":"gemma","mustAccept":true}},
          {"id":"big","displayName":"Big","model":"big@latest","minRamGb":64,"tasks":["llm_chat"],"capabilities":["text"]},
          {"id":"vision","displayName":"Vision","model":"vision@latest","tasks":["llm_ask_image","llm_chat"],"capabilities":["text","image","audio","tools"]},
          {"id":"embed","displayName":"Embed","model":"embed@latest","tasks":["smart_album","decision_lab","video_moment_finder"],"capabilities":["embed","embed_image"]},
          {"id":"garden","displayName":"Garden","model":"garden@latest","tasks":["llm_tiny_garden"],"capabilities":["text","tools"]},
          {"id":"actions","displayName":"Actions","model":"actions@latest","tasks":["llm_mobile_actions"],"capabilities":["text","tools"]},
          {"id":"later","displayName":"Later","model":"later@latest","tasks":["llm_chat"],"status":"pending"}
        ]}
        """.trimIndent()
    }
}
