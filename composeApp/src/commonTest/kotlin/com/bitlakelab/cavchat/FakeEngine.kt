package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.engine.MeshClient
import com.bitlakelab.cavchat.engine.RuntimeOpener
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * A Koin module that gives the app [client] as its model runtime, in place of the platform's:
 * `initKoin(desktopModule, LaunchOptions(...), fakeEngine())`.
 */
fun fakeEngine(client: MeshClient = FakeMeshClient(null, tokenDelayMs = 1, stepDelayMs = 1)): Module = module {
    single<RuntimeOpener> { RuntimeOpener { client } }
}
