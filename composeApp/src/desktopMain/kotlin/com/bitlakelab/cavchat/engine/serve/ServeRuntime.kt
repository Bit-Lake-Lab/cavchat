package com.bitlakelab.cavchat.engine.serve

import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeOpener
import com.bitlakelab.cavs.mesh.MeshConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.util.concurrent.TimeUnit

/**
 * The desktop's runtime: the computer's shared `cavs-mesh serve`, found or started on first use.
 * The source and data directory the app would give an embedded runtime do not apply: serve runs
 * on the shared folder, with the hub its `config.json` names (MODELS.md §1).
 */
class ServeRuntimeOpener(private val totalRamBytes: Long) : RuntimeOpener {
    private val http by lazy { serveHttpClient() }
    val locator by lazy { ServeLocator(SharedRuntime.folder(), { BundledMesh.find() }, http) }

    override fun open(config: MeshConfig): MeshClient = ServeMeshClient(locator, http, totalRamBytes)
}

/** Streams stay open as long as serve keeps them (its keep-alives come every 15 s); calls set their own limits. */
fun serveHttpClient(): HttpClient = HttpClient(OkHttp) {
    engine {
        config {
            readTimeout(0, TimeUnit.SECONDS)
            writeTimeout(0, TimeUnit.SECONDS)
            callTimeout(0, TimeUnit.SECONDS)
            connectTimeout(5, TimeUnit.SECONDS)
        }
    }
    install(HttpTimeout)
}
