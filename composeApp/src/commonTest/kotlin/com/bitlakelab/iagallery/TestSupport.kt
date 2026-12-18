package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.platform.Files
import com.bitlakelab.iagallery.platform.Os
import com.bitlakelab.iagallery.platform.Platform
import io.ktor.client.engine.mock.respond
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

class TestPlatform(
    override val totalRamBytes: Long = 8L * 1024 * 1024 * 1024,
    override val defaultSourceUrl: String = "http://127.0.0.1:8787",
) : Platform {
    override val os = Os.Desktop
    override val description = "test"
    override val isEmulator = false
    override val dataDir: String = Files.join(
        SystemTemporaryDirectory.toString(), "iag-test-" + Random.nextLong().toULong().toString(16),
    ).also { Files.mkdirs(it) }
}

/** The app's core wired the way Koin wires it, on the demo engine, in a scratch data dir. */
class TestApp(
    scope: kotlinx.coroutines.CoroutineScope,
    catalogJson: String = DEFAULT_CATALOG,
    ramGb: Long = 8,
    /** A runtime stand-in; without it the app runs on the demo engine. */
    runtime: ((com.bitlakelab.cavs.mesh.MeshConfig) -> com.bitlakelab.iagallery.engine.MeshClient)? = null,
) {
    val platform = TestPlatform(totalRamBytes = ramGb * 1024 * 1024 * 1024)
    val settings = com.bitlakelab.iagallery.settings.SettingsRepository(platform).also {
        if (runtime == null) it.update { s -> s.copy(engineMode = com.bitlakelab.iagallery.settings.EngineMode.Demo) }
    }
    val engines = com.bitlakelab.iagallery.engine.EngineManager(settings, platform, scope, runtime ?: { error("no runtime") })
    val catalog = com.bitlakelab.iagallery.catalog.CatalogRepository(
        settings, platform, engines,
        io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { respond("", io.ktor.http.HttpStatusCode.NotFound) }),
        { catalogJson }, scope,
    )
    val models = com.bitlakelab.iagallery.models.ModelManager(engines, catalog, settings, platform, scope)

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
