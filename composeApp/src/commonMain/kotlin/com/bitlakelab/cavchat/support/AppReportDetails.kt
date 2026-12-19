package com.bitlakelab.cavchat.support

import com.bitlakelab.cavchat.AppInfo
import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountPlatform
import com.bitlakelab.cavchat.cavcode.CavCodeRemote
import com.bitlakelab.cavchat.engine.EngineManager
import com.bitlakelab.cavchat.models.ModelManager
import com.bitlakelab.cavchat.platform.Platform
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * [ReportDetailsSource] from the app's own services. The device's model and OS come from the
 * account's device description (the same the account page shows; its name is not used), the
 * rest from the runtime, the model picked last and the CavCode list already loaded. Nothing is
 * asked of the network except the runtime's device, with a short timeout.
 */
class AppReportDetails(
    private val platform: Platform,
    private val accountPlatform: AccountPlatform,
    private val engines: EngineManager,
    private val models: ModelManager,
    private val settings: SettingsRepository,
    private val account: AccountManager,
    private val cavcode: CavCodeRemote,
    private val locale: () -> String,
) : ReportDetailsSource {

    override suspend fun collect(screen: String): ReportDetails {
        val device = withContext(Dispatchers.Default) { device() }
        return ReportDetailsBuilder.build(AppInfo.NAME, AppInfo.VERSION, device, app(), locale(), screen)
    }

    private fun device(): DeviceFacts {
        val info = runCatching { accountPlatform.device(installationId = "", appVersion = AppInfo.VERSION).clean() }.getOrNull()
        return DeviceFacts(
            platform = accountPlatform.client,
            osVersion = info?.osVersion,
            model = info?.model,
            memoryBytes = platform.totalRamBytes,
        )
    }

    private suspend fun app(): AppFacts {
        val engine = engines.state.value
        val model = settings.settings.value.let { it.lastModel.ifBlank { it.defaultModel } }.ifBlank { null }
        val loadedOn = model?.let { models.loadedDevices.value[it] }?.lowercase()
        val gpu = runtimeGpu()
        return AppFacts(
            runtime = if (engine.available) "${engine.kind} ${engine.runtimeVersion}".trim() else "unavailable",
            model = model,
            backend = when {
                model == null -> null
                loadedOn == null || loadedOn.isBlank() -> "auto"
                loadedOn == "cpu" -> "cpu"
                else -> "gpu"
            },
            gpu = loadedOn?.takeIf { it != "cpu" && it != "gpu" && it.isNotBlank() } ?: gpu,
            signedIn = account.signedIn,
            cavcodeComputers = if (account.signedIn) cavcode.state.value.hosts.size else 0,
        )
    }

    /** The runtime's GPU, as it describes it; null without one, or when it does not answer soon. */
    private suspend fun runtimeGpu(): String? = try {
        if (!engines.state.value.available) null
        else withTimeoutOrNull(3.seconds) { engines.client.deviceInfo() }?.gpus?.firstOrNull()
            ?.let { g -> if (g.backend.isNotBlank() && g.backend != g.name) "${g.name} (${g.backend})" else g.name }
            ?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
