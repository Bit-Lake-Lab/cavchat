package com.bitlakelab.cavchat.di

import com.bitlakelab.cavchat.AppStartup
import com.bitlakelab.cavchat.LaunchOptions
import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.catalog.CatalogRepository
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.engine.RuntimeOpener
import com.bitlakelab.cavchat.engine.RuntimeSupport
import com.bitlakelab.cavchat.p2p.stopP2pOnSignOut
import com.bitlakelab.cavchat.resources.Res
import com.bitlakelab.cavchat.settings.SettingsRepository
import com.bitlakelab.cavchat.feature.chat.ConversationStore
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.ui.chat.ChatViewModel
import com.bitlakelab.cavchat.feature.agent.AgentToolbox
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.ui.settings.SettingsViewModel
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val APP_SCOPE = named("appScope")

/** Whether this run takes test overrides (a Boolean single, below). */
val TEST_OVERRIDES = named("testOverrides")

val appModule = module {
    single(APP_SCOPE) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single { SettingsRepository(get()) }
    // the platform's runtime: a platform module may provide its own opener (desktop: the shared
    // runtime); phones use the runtime embedded in the app
    single {
        // phones: the embedded runtime, which names models by the catalog's references
        val opener = getOrNull<RuntimeOpener>() ?: RuntimeOpener.embedded {
            com.bitlakelab.cavchat.engine.ModelRefs.of(get<CatalogRepository>().catalog.value.models)
        }
        EngineManager(get(), get(), get(APP_SCOPE), opener::open)
    }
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
            // nothing is bundled: the catalog comes from the hub, and the copy fetched last is kept
            bundled = { CatalogRepository.EMPTY },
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
            appleRevocation = rest,
        ).also { account ->
            if (testSession != null && testToken != null) account.signInWith { testSession.signIn(testToken) }
        }
    }
    // Test overrides: a debug build (allowsEndpointOverride is false in every release build)
    // pointed at another account API than CavChat's by its launch options. Only then does the app
    // trust the contract's test authority (DIRECT.md §5.2) or keep http:// iroh relays.
    single(TEST_OVERRIDES) {
        get<com.bitlakelab.cavchat.account.AccountPlatform>().allowsEndpointOverride &&
            get<com.bitlakelab.cavchat.account.AccountEndpoints>().isDevelopment
    }
    // The p2p engine (cavchat-p2p): started on first use by a direct connection, stopped on
    // sign-out with this device's key, which is kept per session (DIRECT.md §4, §5.1)
    single {
        val p = get<com.bitlakelab.cavchat.account.AccountPlatform>()
        val account = get<com.bitlakelab.cavchat.account.AccountManager>()
        val scope = get<CoroutineScope>(APP_SCOPE)
        val keyStore = p.secureStore("p2p-key")
        // a key without this installation's id is a previous install's (iOS keeps the Keychain)
        if (get<SettingsRepository>().settings.value.installationId.isBlank()) runCatching { keyStore.clear() }
        val engine = com.bitlakelab.cavchat.p2p.P2pEngine(
            backends = getOrNull<com.bitlakelab.cavchat.p2p.P2pBackendFactory>() ?: com.bitlakelab.cavchat.p2p.P2pBackendFactory { null },
            deviceKey = com.bitlakelab.cavchat.account.SessionBoundStore(keyStore) { account.sessionId },
            scope = scope,
            allowHttpRelays = get<Boolean>(TEST_OVERRIDES),
        )
        scope.stopP2pOnSignOut(engine, account.state)
        engine
    }
    // Local sessions with CavCode (DIRECT.md §5): this device's certificate, the account's computers
    // on this network and sessions with them, while a CavCode screen or connection uses them
    single {
        val p = get<com.bitlakelab.cavchat.account.AccountPlatform>()
        val account = get<com.bitlakelab.cavchat.account.AccountManager>()
        val cloud = get<com.bitlakelab.cavchat.account.CloudApi>()
        val settings = get<SettingsRepository>()
        val scope = get<CoroutineScope>(APP_SCOPE)
        val engine = get<com.bitlakelab.cavchat.p2p.P2pEngine>()
        val certStore = p.secureStore("p2p-cert")
        // a certificate without this installation's id is a previous install's (iOS keeps the Keychain)
        if (settings.settings.value.installationId.isBlank()) runCatching { certStore.clear() }
        // the contract's test authority only with test overrides (§5.2)
        val trustTest = get<Boolean>(TEST_OVERRIDES)
        val identity = com.bitlakelab.cavchat.cavcode.local.LocalIdentity(
            engine = engine,
            api = object : com.bitlakelab.cavchat.cavcode.local.CertificateApi {
                override suspend fun issue(proof: String) =
                    account.authorizedOrThrow { cloud.remoteCertificate(it, proof) } ?: error("signed out")
                override suspend fun revocations() =
                    account.authorizedOrThrow { cloud.remoteRevocations(it) } ?: error("signed out")
            },
            store = com.bitlakelab.cavchat.account.SessionBoundStore(certStore) { account.sessionId },
            authorities = com.bitlakelab.cavchat.cavcode.local.TrustAnchors.forBuild(trustTest),
            sessionId = { account.sessionId },
            now = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
        )
        com.bitlakelab.cavchat.cavcode.local.LocalNetwork(
            engine = engine,
            identity = identity,
            browser = getOrNull<com.bitlakelab.cavchat.cavcode.local.LocalBrowser>() ?: com.bitlakelab.cavchat.cavcode.local.EngineBrowser(),
            enabled = settings.settings.map { it.findComputersNearby }
                .stateIn(scope, SharingStarted.Eagerly, settings.settings.value.findComputersNearby),
            accountStates = account.state,
            info = {
                val device = p.device(settings.installationId(), com.bitlakelab.cavchat.AppInfo.VERSION)
                com.bitlakelab.cavchat.cavcode.remote.LocalClientInfo(name = device.name, platform = p.client)
            },
            scope = scope,
        )
    }
    // CavCode remote sessions: nothing connects until a signed-in user opens a computer
    single {
        val cloud = get<com.bitlakelab.cavchat.account.CloudApi>()
        val account = get<com.bitlakelab.cavchat.account.AccountManager>()
        val settings = get<SettingsRepository>()
        val scope = get<CoroutineScope>(APP_SCOPE)
        // direct connections while Settings allows them: the LAN first, then iroh (DIRECT.md §3, §4)
        val direct = com.bitlakelab.cavchat.cavcode.remote.DirectConfig(
            enabled = settings.settings.map { it.directConnections }.stateIn(scope, SharingStarted.Eagerly, settings.settings.value.directConnections),
            paths = listOf(
                com.bitlakelab.cavchat.cavcode.remote.LanPath(
                    com.bitlakelab.cavchat.cavcode.remote.KtorStreamConnector(),
                    allowLoopback = get<com.bitlakelab.cavchat.account.AccountEndpoints>().isDevelopment,
                ),
                com.bitlakelab.cavchat.cavcode.remote.IrohPath(get()),
            ),
        )
        com.bitlakelab.cavchat.cavcode.CavCodeRemote(
            account = account,
            hosts = { account.authorizedOrThrow { auth -> cloud.remoteHosts(auth) } },
            transport = com.bitlakelab.cavchat.cavcode.remote.KtorRelayTransport(
                com.bitlakelab.cavchat.cavcode.remote.relayHttpClient(), cloud,
            ) { account.authorized { it } },
            scope = scope,
            pauseInBackground = get<com.bitlakelab.cavchat.account.AccountPlatform>().client in setOf("android", "ios"),
            direct = direct,
            networkChanges = getOrNull<com.bitlakelab.cavchat.platform.NetworkMonitor>()?.changes() ?: emptyFlow(),
            local = get(),
        )
    }
    // "Report a problem": tickets for Bit Lake Lab Support; nothing is sent until the user sends one
    single {
        com.bitlakelab.cavchat.support.SupportConfig.resolve(
            get<com.bitlakelab.cavchat.account.AccountPlatform>().allowsEndpointOverride, get<LaunchRequests>().options.values,
        )
    }
    single<com.bitlakelab.cavchat.support.SupportClient> { com.bitlakelab.cavchat.support.KtorSupportClient.create(get()) }
    single { com.bitlakelab.cavchat.ui.support.ReportProblemLauncher(get()) }
    single<com.bitlakelab.cavchat.support.ReporterIdentity> {
        com.bitlakelab.cavchat.support.AccountReporterIdentity(get(), get(), get(APP_SCOPE))
    }
    single<com.bitlakelab.cavchat.support.ReportDetailsSource> {
        com.bitlakelab.cavchat.support.AppReportDetails(get(), get(), get(), get(), get(), get(), get(), ::currentLocale)
    }
    factory { com.bitlakelab.cavchat.support.ReportImages() }
    viewModel { com.bitlakelab.cavchat.ui.support.ReportProblemViewModel(get(), get(), get(), get(), ::currentLocale) }
    viewModel { com.bitlakelab.cavchat.ui.cavcode.CavCodeHostsViewModel(get(), get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.cavcode.CavCodeHostViewModel(p.get(), get()) }
    viewModel { p -> com.bitlakelab.cavchat.ui.cavcode.CavCodeSessionViewModel(p[0], p[1], get()) }
    single { com.bitlakelab.cavchat.feature.voice.VoiceService(get(), get(), get(), get(), get(), get(), get(APP_SCOPE)) }
    // the catalog (and with it the engine) made after the launch options are in the settings
    single {
        AppStartup({ get<CatalogRepository>() }, get(), get(), get(APP_SCOPE)) {
            // installs the app was doing when it last closed go on from what is on disk
            runCatching { get<ModelManager>().resumeInstalls() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            getOrNull<com.bitlakelab.cavchat.models.PreviousStore>()?.migrate()
        }
    }
    viewModel { SettingsViewModel(get(), get(), get(), get(), get(), get(), get(), getOrNull()) }
    viewModel { com.bitlakelab.cavchat.ui.settings.SkillsViewModel(get(), get()) }
    viewModel { p -> 
        ChatViewModel(
            p.get(), p.getOrNull(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
            // the desktop's runtime gives a model more context than phones have memory for
            com.bitlakelab.cavchat.feature.workspace.ChatFiles(get(), if (get<Platform>().os == com.bitlakelab.cavchat.platform.Os.Desktop) 32_768 else ModelManager.MAX_CONTEXT),
        )
    }
}

/** The device's language as a BCP 47 tag ("es-ES"), as the system reports it now. */
private fun currentLocale(): String = androidx.compose.ui.text.intl.Locale.current.toLanguageTag()

/** Starts Koin with the platform's module (which provides [com.bitlakelab.cavchat.platform.Platform]). */
fun initKoin(platformModule: Module, options: LaunchOptions = LaunchOptions(), vararg overrides: Module): KoinApplication {
    // [overrides] replace what the modules before them provide (tests: a fake runtime)
    val app = startKoin { modules(listOf(platformModule, appModule) + overrides) }
    app.koin.get<AppStartup>().start(options)
    return app
}
