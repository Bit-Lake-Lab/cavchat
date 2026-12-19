package com.bitlakelab.cavchat.di

import com.bitlakelab.cavchat.AppStartup
import com.bitlakelab.cavchat.LaunchOptions
import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.RuntimeSupport
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavchat.feature.agent.AgentToolbox
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.ui.agent.AgentViewModel
import com.bitlakelab.cavchat.feature.actions.MobileActions
import com.bitlakelab.cavchat.ui.actions.MobileActionsViewModel
import com.bitlakelab.cavchat.ui.garden.TinyGardenViewModel
import com.bitlakelab.cavchat.ui.promptlab.PromptLabViewModel
import com.bitlakelab.cavchat.ui.home.HomeViewModel
import com.bitlakelab.cavchat.ui.models.ModelInfoViewModel
import com.bitlakelab.cavchat.ui.models.ModelsViewModel
import com.bitlakelab.cavchat.ui.settings.SettingsViewModel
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
    // the optional account: nothing here reaches the network until the user signs in
    single {
        val p = get<com.bitlakelab.cavchat.account.AccountPlatform>()
        com.bitlakelab.cavchat.account.AccountEndpoints.resolve(p.allowsEndpointOverride, get<LaunchRequests>().options.values)
    }
    single {
        val p = get<com.bitlakelab.cavchat.account.AccountPlatform>()
        val endpoints = get<com.bitlakelab.cavchat.account.AccountEndpoints>()
        com.bitlakelab.cavchat.account.CloudApi(get<HttpClient>(), endpoints.api, p.client, com.bitlakelab.cavchat.AppInfo.VERSION)
    }
    single {
        val p = get<com.bitlakelab.cavchat.account.AccountPlatform>()
        val endpoints = get<com.bitlakelab.cavchat.account.AccountEndpoints>()
        val http = get<HttpClient>()
        val settings = get<SettingsRepository>()
        val store = p.secureStore
        // An account without this installation's id is a previous install's (iOS keeps the
        // Keychain when the app is removed, not its settings): forget it.
        if (settings.settings.value.installationId.isBlank()) runCatching { if (store.read() != null) store.clear() }
        val rest = com.bitlakelab.cavchat.account.FirebaseAuthRest(
            http, p.firebaseApiKey, endpoints.identityToolkit, endpoints.secureToken, p.firebaseHeaders,
        )
        // test runs: `account-test-token` signs in with a Firebase custom token instead of Google or Apple
        val testToken = get<LaunchRequests>().options.values["account-test-token"]
            ?.takeIf { p.allowsEndpointOverride && it.isNotBlank() }
        val testSession = testToken?.let { com.bitlakelab.cavchat.account.CustomTokenSession(rest) }
        if (testSession == null) com.bitlakelab.cavchat.account.ensureSignInConfigured()
        com.bitlakelab.cavchat.account.AccountManager(
            cloud = get(),
            firebase = testSession ?: com.bitlakelab.cavchat.account.KmpAuthSession,
            store = store,
            device = { p.device(settings.installationId(), com.bitlakelab.cavchat.AppInfo.VERSION) },
            scope = get(APP_SCOPE),
            appVersion = com.bitlakelab.cavchat.AppInfo.VERSION,
            legacyAuth = rest,
        ).also { account ->
            if (testSession != null && testToken != null) account.signInWith { testSession.signIn(testToken) }
        }
    }
    // CavCode remote sessions: nothing connects until a signed-in user opens a computer
    single {
        val cloud = get<com.bitlakelab.cavchat.account.CloudApi>()
        val account = get<com.bitlakelab.cavchat.account.AccountManager>()
        com.bitlakelab.cavchat.cavcode.CavCodeRemote(
            account = account,
            hosts = { account.authorizedOrThrow { auth -> cloud.remoteHosts(auth) } },
            transport = com.bitlakelab.cavchat.cavcode.remote.KtorRelayTransport(
                com.bitlakelab.cavchat.cavcode.remote.relayHttpClient(), cloud,
            ) { account.authorized { it } },
            scope = get(APP_SCOPE),
            pauseInBackground = get<com.bitlakelab.cavchat.account.AccountPlatform>().client in setOf("android", "ios"),
        )
    }
    viewModel { com.bitlakelab.cavchat.ui.cavcode.CavCodeHostsViewModel(get(), get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.cavcode.CavCodeHostViewModel(p.get(), get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.cavcode.CavCodeSessionViewModel(p[0], p[1], get()) }
    single { com.bitlakelab.cavchat.feature.voice.VoiceService(get(), get(), get(), get(), get(), get(), get(APP_SCOPE)) }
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
    single { com.bitlakelab.cavchat.feature.benchmark.BenchmarkStore(get()) }
    single { com.bitlakelab.cavchat.feature.scrapbook.ScrapbookStore(get<Platform>().dataDir) }
    single { com.bitlakelab.cavchat.feature.embed.Embedder(get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.embed.DocsRagViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get(), { Res.readBytes(it) }, get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.embed.VideoMomentsViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.embed.MediaSearchViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.embed.DecisionLabViewModel(p.getOrNull(), get(), get(), get(), get(), get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.scrapbook.ScrapbookViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get()) }
    viewModel { p ->
        com.bitlakelab.cavchat.ui.benchmark.BenchmarkViewModel(p.getOrNull(), get(), get(), get(), get(), get(), get()) { Res.readBytes(it) }
    }
    viewModel { p -> ChatViewModel(p.get(), p.getOrNull(), get(), get(), get(), get(), get(), get(), get()) }
}

/** Starts Koin with the platform's module (which provides [com.bitlakelab.cavchat.platform.Platform]). */
fun initKoin(platformModule: Module, options: LaunchOptions = LaunchOptions()): KoinApplication {
    val app = startKoin { modules(platformModule, appModule) }
    app.koin.get<AppStartup>().start(options)
    return app
}
