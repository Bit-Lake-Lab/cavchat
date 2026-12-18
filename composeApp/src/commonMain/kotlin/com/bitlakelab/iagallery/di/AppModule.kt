package com.bitlakelab.iagallery.di

import com.bitlakelab.iagallery.AppStartup
import com.bitlakelab.iagallery.LaunchOptions
import com.bitlakelab.iagallery.LaunchRequests
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.engine.RuntimeSupport
import com.bitlakelab.iagallery.resources.Res
import com.bitlakelab.iagallery.settings.SettingsRepository
import com.bitlakelab.iagallery.feature.chat.ConversationStore
import com.bitlakelab.iagallery.models.ModelManager
import com.bitlakelab.iagallery.ui.chat.ChatViewModel
import com.bitlakelab.iagallery.feature.agent.AgentToolbox
import com.bitlakelab.iagallery.feature.agent.SkillRepository
import com.bitlakelab.iagallery.platform.Platform
import com.bitlakelab.iagallery.ui.agent.AgentViewModel
import com.bitlakelab.iagallery.feature.actions.MobileActions
import com.bitlakelab.iagallery.ui.actions.MobileActionsViewModel
import com.bitlakelab.iagallery.ui.garden.TinyGardenViewModel
import com.bitlakelab.iagallery.ui.promptlab.PromptLabViewModel
import com.bitlakelab.iagallery.ui.home.HomeViewModel
import com.bitlakelab.iagallery.ui.models.ModelInfoViewModel
import com.bitlakelab.iagallery.ui.models.ModelsViewModel
import com.bitlakelab.iagallery.ui.settings.SettingsViewModel
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val APP_SCOPE = named("appScope")

val appModule = module {
    single(APP_SCOPE) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single { SettingsRepository(get()) }
    single { EngineManager(get(), get(), get(APP_SCOPE)) }
    single {
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000
                requestTimeoutMillis = 30_000
            }
        }
    }
    single {
        CatalogRepository(
            settings = get(), platform = get(), engines = get(), http = get(),
            bundled = { Res.readBytes("files/catalog.json").decodeToString() },
            scope = get(APP_SCOPE),
        )
    }
    single { ModelManager(get(), get(), get(), get(), get(APP_SCOPE)) }
    single { ConversationStore(get()) }
    single { RuntimeSupport() }
    single { SkillRepository(get(), get()) { Res.readBytes(it) } }
    single { AgentToolbox(get(), get(), get(), get(), get<Platform>().dataDir) }
    single { LaunchRequests() }
    single { com.bitlakelab.iagallery.feature.voice.VoiceService(get(), get(), get(), get(), get(), get(), get(APP_SCOPE)) }
    // the catalog (and with it the engine) made after the launch options are in the settings
    single { AppStartup({ get<CatalogRepository>() }, get(), get(), get(APP_SCOPE)) }
    viewModel { HomeViewModel(get(), get()) }
    viewModel { SettingsViewModel(get(), get(), get(), get(), get(), get()) }
    viewModel { p -> ModelsViewModel(p.getOrNull(), get(), get(), get(), get(), get()) }
    viewModel { p -> ModelInfoViewModel(p.get(), get(), get()) }
    single { MobileActions(get()) }
    viewModel { p -> MobileActionsViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { p -> TinyGardenViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { p -> AgentViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { p -> PromptLabViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get()) }
    single { com.bitlakelab.iagallery.feature.benchmark.BenchmarkStore(get()) }
    single { com.bitlakelab.iagallery.feature.scrapbook.ScrapbookStore(get<Platform>().dataDir) }
    single { com.bitlakelab.iagallery.feature.embed.Embedder(get()) }
    viewModel { p -> com.bitlakelab.iagallery.ui.embed.DocsRagViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get(), { Res.readBytes(it) }, get()) }
    viewModel { p -> com.bitlakelab.iagallery.ui.embed.VideoMomentsViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { p -> com.bitlakelab.iagallery.ui.embed.MediaSearchViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get()) }
    viewModel { p -> com.bitlakelab.iagallery.ui.embed.DecisionLabViewModel(p.getOrNull(), get(), get(), get(), get(), get()) }
    viewModel { p -> com.bitlakelab.iagallery.ui.scrapbook.ScrapbookViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get()) }
    viewModel { p ->
        com.bitlakelab.iagallery.ui.benchmark.BenchmarkViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get()) { Res.readBytes(it) }
    }
    viewModel { p -> ChatViewModel(p.get(), p.getOrNull(), get(), get(), get(), get(), get(), get(), get()) }
}

/** Starts Koin with the platform's module (which provides [com.bitlakelab.iagallery.platform.Platform]). */
fun initKoin(platformModule: Module, options: LaunchOptions = LaunchOptions()): KoinApplication {
    val app = startKoin { modules(platformModule, appModule) }
    app.koin.get<AppStartup>().start(options)
    return app
}
