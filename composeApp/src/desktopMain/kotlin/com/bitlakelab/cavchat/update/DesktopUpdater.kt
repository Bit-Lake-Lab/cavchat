package com.bitlakelab.cavchat.update

import com.bitlakelab.cavchat.AppInfo
import com.bitlakelab.cavchat.DesktopBuildConfig
import com.bitlakelab.cavchat.account.AccountEndpoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.coroutines.CoroutineContext

/** What the update dialog shows. */
sealed interface UpdateState {
    /** Nothing to show. */
    data object Idle : UpdateState

    /** [release] is newer than [current]; without [canInstall] the website is the way. */
    data class Available(val release: DesktopRelease, val current: String, val canInstall: Boolean) : UpdateState

    data class Downloading(val release: DesktopRelease, val received: Long, val total: Long) : UpdateState

    /** Checking and installing; [asksPassword] while the desktop may ask for the password (Linux). */
    data class Installing(val release: DesktopRelease, val asksPassword: Boolean) : UpdateState

    /** The app quits and the new version starts. */
    data class Restarting(val release: DesktopRelease) : UpdateState

    /** [file] is open in Finder or the package installer, for the user to finish by hand. */
    data class Manual(val release: DesktopRelease, val kind: ManualKind, val file: File) : UpdateState

    /** It didn't work; [release] is offered again by "Try again" when it is known. */
    data class Failed(val release: DesktopRelease?, val reason: FailReason, val detail: String) : UpdateState
}

/**
 * The desktop app's updates: looks at the downloads manifest a little after start-up and then
 * every [UpdatePolicy.CHECK_EVERY], offers a newer version, and on the user's word downloads it,
 * checks it and installs it ([UpdateInstaller]), then quits for the new version to start. Network
 * trouble while checking is silent: the next check tries again.
 */
class DesktopUpdater(
    private val current: String,
    /** The manifest to read; null: never checks (debug builds without a test manifest, runs from Gradle). */
    private val manifestUrl: String?,
    private val platform: String?,
    val target: InstallTarget,
    /** `updates/` in the app's data. */
    private val dir: File,
    private val scope: CoroutineScope,
    private val downloader: UpdateDownloader = UpdateDownloader(),
    private val installer: UpdateInstaller = UpdateInstaller(dir),
    private val fetchManifest: suspend (String) -> String = ::fetch,
    private val openUrl: (String) -> Boolean = { false },
    /** Stops what of this installation still runs (the model runtime) and returns the pids to wait for. */
    private val stopRuntime: (InstallTarget) -> List<Long> = ::stopOwnedRuntime,
    private val osArch: String = System.getProperty("os.arch").orEmpty(),
    /** http manifests and installers: a test manifest on this computer, debug builds only. */
    private val allowHttp: Boolean = false,
    /** `--cavchat-update-accept=<seconds>` (debug builds): accept an offer by itself, for scripted runs. */
    private val autoAccept: Duration? = null,
    private val clock: () -> Instant = { Clock.System.now() },
    /** Where [quit] runs: the window's thread. */
    private val ui: CoroutineContext = Dispatchers.Main,
    private val log: (String) -> Unit = { System.err.println("CavChat: $it") },
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /**
     * Quits the app for the new version (`main` sets the window's exit); the update's helper waits
     * for this process to end.
     */
    @Volatile
    var quit: () -> Unit = { kotlin.system.exitProcess(0) }

    private var dismissed: Dismissal? = null
    private var loop: Job? = null
    private var work: Job? = null
    private var checkedOnce = false

    /** Whether this app checks for updates at all. */
    val enabled: Boolean get() = manifestUrl != null && platform != null

    fun start() {
        if (!enabled || loop != null) return
        loop = scope.launch {
            delay(UpdatePolicy.FIRST_CHECK)
            while (true) {
                runCatching { check() }.onFailure { if (it is CancellationException) throw it }
                delay(UpdatePolicy.CHECK_EVERY)
            }
        }
    }

    /**
     * Reads the manifest and offers its release when [UpdatePolicy.shouldOffer] says so; does
     * nothing while the dialog shows something else. The first check that reaches the manifest
     * also reports how the last update attempt ended and tidies `updates/`.
     */
    suspend fun check() {
        val url = manifestUrl ?: return
        val platform = platform ?: return
        val text = try {
            fetchManifest(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("update check: ${e.javaClass.simpleName}: ${e.message}")
            return
        }
        val first = !checkedOnce
        checkedOnce = true
        val previous = if (first) withContext(Dispatchers.IO) { takePreviousResult() } else null
        val release = UpdateManifest.parse(text, platform, url, osArch, allowHttp)
        val newer = release != null && UpdateManifest.isNewer(release.version, current)
        if (first) withContext(Dispatchers.IO) { tidy(release?.takeIf { newer }) }
        if (release == null || _state.value != UpdateState.Idle) return
        if (previous != null && previous.startsWith("failed") && newer) {
            // the helper started this version again after the installer failed or was cancelled
            _state.value = UpdateState.Failed(release, if (previous.endsWith(":1602")) FailReason.Cancelled else FailReason.Install, previous)
            return
        }
        if (!UpdatePolicy.shouldOffer(current, release, dismissed, clock())) return
        log("update: $current → ${release.version} available")
        _state.value = UpdateState.Available(release, current, target !is InstallTarget.Manual)
        autoAccept?.let { wait ->
            scope.launch {
                delay(wait)
                if ((_state.value as? UpdateState.Available)?.release == release) accept()
            }
        }
    }

    /** "Later": hides the offer until the next start-up (or [UpdatePolicy.REMIND_AFTER]). */
    fun later() {
        offered()?.let { dismissed = Dismissal(it.version, clock()) }
        _state.value = UpdateState.Idle
    }

    /** "Update and restart" (or "Try again"); without an installation to update, opens the website. */
    fun accept() {
        val release = offered() ?: return
        if (work?.isActive == true) return
        if (target is InstallTarget.Manual) {
            openWebsite()
            return
        }
        work = scope.launch { run(release) }
    }

    /** Stops a download; the offer comes back with the next start-up or check, as after "Later". */
    fun cancel() {
        val s = _state.value
        if (s !is UpdateState.Downloading) return
        work?.cancel()
        dismissed = Dismissal(s.release.version, clock())
        _state.value = UpdateState.Idle
    }

    /** "Download from the website": the page with every platform's installer. */
    fun openWebsite() {
        offered()?.let { dismissed = Dismissal(it.version, clock()) }
        openUrl(WEBSITE)
        _state.value = UpdateState.Idle
    }

    /** Closes a message (a failure, the steps by hand). */
    fun close() = later()

    private fun offered(): DesktopRelease? = when (val s = _state.value) {
        is UpdateState.Available -> s.release
        is UpdateState.Failed -> s.release
        is UpdateState.Manual -> s.release
        is UpdateState.Downloading -> s.release
        else -> null
    }

    private suspend fun run(release: DesktopRelease) {
        _state.value = UpdateState.Downloading(release, 0, release.size)
        val file = try {
            downloader.download(release, dir) { received, total ->
                if (_state.value is UpdateState.Downloading) _state.value = UpdateState.Downloading(release, received, total)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpdateDownloadException) {
            log("update download: ${e.message}")
            val reason = if (e.reason == UpdateDownloadException.Reason.Verification) FailReason.Verification else FailReason.Network
            _state.value = UpdateState.Failed(release, reason, e.message.orEmpty())
            return
        }
        _state.value = UpdateState.Installing(release, asksPassword = target is InstallTarget.LinuxDeb)
        val outcome = try {
            installer.install(target, file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            InstallOutcome.Failed(FailReason.Install, "${e.javaClass.simpleName}: ${e.message}")
        }
        when (outcome) {
            is InstallOutcome.Failed -> {
                log("update install: ${outcome.reason} ${outcome.detail}")
                _state.value = UpdateState.Failed(release, outcome.reason, outcome.detail)
            }
            is InstallOutcome.Manual -> _state.value = UpdateState.Manual(release, outcome.kind, outcome.file)
            is InstallOutcome.Restart -> {
                _state.value = UpdateState.Restarting(release)
                try {
                    val pids = withContext(Dispatchers.IO) { stopRuntime(target) }
                    withContext(Dispatchers.IO) { outcome.handOver(pids) }
                } catch (e: Exception) {
                    log("update hand-over: ${e.javaClass.simpleName}: ${e.message}")
                    _state.value = UpdateState.Failed(release, FailReason.Install, e.message.orEmpty())
                    return
                }
                log("update: quitting for ${release.version}")
                withContext(ui) { quit() }
            }
        }
    }

    /** How the helper's last run ended (`ok`, `failed:<why>`), read once and removed. */
    private fun takePreviousResult(): String? {
        val f = installer.result
        val text = runCatching { f.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        f.delete()
        log("last update: $text")
        return text
    }

    /**
     * Removes what earlier updates left in `updates/` and a staged bundle: all but the installer of
     * [offered] (a version still to install) and the logs, so the one just installed goes too.
     */
    private fun tidy(offered: DesktopRelease?) {
        val keep = setOfNotNull(offered?.fileName, UpdateInstaller.LOG_FILE, UpdateInstaller.MSI_LOG_FILE)
        dir.listFiles().orEmpty().filter { it.name !in keep }.forEach { runCatching { it.deleteRecursively() } }
        (target as? InstallTarget.MacBundle)?.let { installer.stagedFor(it.bundle) }?.takeIf { it.exists() }?.let { runCatching { it.deleteRecursively() } }
    }

    companion object {
        /** Where every platform's installer is, for whatever the app can't do itself. */
        const val WEBSITE = AccountEndpoints.WEB

        /** The app's updater, set up for how it runs: [values] are its launch options, [dataDir] its data folder. */
        fun create(values: Map<String, String>, dataDir: String, scope: CoroutineScope, openUrl: (String) -> Boolean): DesktopUpdater {
            val debug = DesktopBuildConfig.DEBUG
            val packaged = !System.getProperty("jpackage.app-path").isNullOrBlank()
            return DesktopUpdater(
                current = AppInfo.VERSION,
                manifestUrl = UpdatePolicy.manifestUrl(debug, packaged, values[UpdatePolicy.MANIFEST_OPTION]),
                platform = UpdateManifest.platformFor(System.getProperty("os.name").orEmpty()),
                target = InstallTarget.detect(),
                dir = File(dataDir, "updates"),
                scope = scope,
                openUrl = openUrl,
                allowHttp = debug,
                autoAccept = values["update-accept"]?.toIntOrNull()?.takeIf { debug && it >= 0 }?.seconds,
            )
        }

        /** The manifest's text; throws on a network error or another status than 200. */
        suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
            val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(java.time.Duration.ofSeconds(10)).build()
            val response = client.send(
                HttpRequest.newBuilder(URI(url)).timeout(java.time.Duration.ofSeconds(20)).header("Accept", "application/json").GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            if (response.statusCode() != 200) throw java.io.IOException("HTTP ${response.statusCode()}")
            response.body()
        }

        /** Stops the shared runtime when it runs this installation's binary; its pid, to wait for. */
        fun stopOwnedRuntime(target: InstallTarget): List<Long> {
            val root = target.root ?: return emptyList()
            val pid = OwnedRuntime.pid(root) ?: return emptyList()
            System.err.println("CavChat: stopping the model runtime ($pid) of this installation for the update")
            OwnedRuntime.stop(pid)
            return listOf(pid)
        }
    }
}
