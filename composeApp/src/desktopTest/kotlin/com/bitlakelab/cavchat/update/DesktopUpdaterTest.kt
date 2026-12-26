package com.bitlakelab.cavchat.update

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * The updater's decisions end to end against a manifest and an installer served on this computer,
 * with stand-ins for the commands that would install it: offer, "Later", the download and its
 * checks, the hand-over and the quit, the website, the outcome of the last attempt.
 */
class DesktopUpdaterTest {
    private val dir: File = Files.createTempDirectory("cavchat-updater").toFile()
    private val updates = File(dir, "updates")
    private val payload = Random(3).nextBytes(300_000)
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/f") { ex -> ex.sendResponseHeaders(200, payload.size.toLong()); ex.responseBody.use { it.write(payload) } }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var version = "0.1.3"
    private var manifestSha = sha
    private var offline = false
    private var now = Instant.parse("2026-12-26T12:00:00Z")
    private val opened = mutableListOf<String>()
    private val spawned = mutableListOf<List<String>>()
    private var quits = 0
    private var stopped = 0

    private fun manifest() = """{"platforms":[{"id":"windows","kind":"desktop","status":"available","version":"$version",
        "url":"$base/f","file_name":"CavChat-$version-windows-x64.msi","size":${payload.size},"sha256":"$manifestSha"}]}"""

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun updater(
        target: InstallTarget = InstallTarget.WindowsMsi(File("C:\\Program Files\\CavChat\\CavChat.exe")),
        manifestUrl: String? = "$base/m",
        autoAccept: kotlin.time.Duration? = null,
    ) = DesktopUpdater(
        current = "0.1.2",
        manifestUrl = manifestUrl,
        platform = "windows",
        target = target,
        dir = updates,
        scope = scope,
        installer = UpdateInstaller(updates, { _, _ -> CommandResult(0, "") }, { cmd, _ -> spawned += cmd }, pid = 777, env = emptyMap()),
        fetchManifest = { if (offline) throw IOException("offline") else manifest() },
        openUrl = { opened += it; true },
        stopRuntime = { stopped++; listOf(4242L) },
        osArch = "amd64",
        allowHttp = true,
        autoAccept = autoAccept,
        clock = { now },
        ui = Dispatchers.Unconfined,
        log = {},
    ).apply { quit = { quits++ } }

    private suspend fun DesktopUpdater.awaitState(test: (UpdateState) -> Boolean): UpdateState =
        withTimeout(15_000) { state.first(test) }

    @Test
    fun offersANewerVersion() = runBlocking<Unit> {
        val u = updater()
        u.check()
        val s = assertIs<UpdateState.Available>(u.state.value)
        assertEquals("0.1.3", s.release.version)
        assertEquals("0.1.2", s.current)
        assertTrue(s.canInstall)
    }

    @Test
    fun staysQuietWhenUpToDateOrOffline() = runBlocking<Unit> {
        version = "0.1.2"
        val u = updater()
        u.check()
        assertEquals(UpdateState.Idle, u.state.value)
        version = "0.1.3"
        offline = true
        u.check()
        assertEquals(UpdateState.Idle, u.state.value)
        offline = false
        u.check()
        assertIs<UpdateState.Available>(u.state.value)
    }

    @Test
    fun neverChecksWithoutAManifest() = runBlocking<Unit> {
        val u = updater(manifestUrl = null)
        assertFalse(u.enabled)
        u.start()
        u.check()
        assertEquals(UpdateState.Idle, u.state.value)
    }

    @Test
    fun laterHidesTheOfferForADayOrUntilANewerOne() = runBlocking<Unit> {
        val u = updater()
        u.check()
        u.later()
        assertEquals(UpdateState.Idle, u.state.value)
        now += 6.hours
        u.check()
        assertEquals(UpdateState.Idle, u.state.value)
        version = "0.1.4"
        u.check()
        assertEquals("0.1.4", assertIs<UpdateState.Available>(u.state.value).release.version)
        u.later()
        now += 25.hours
        u.check()
        assertIs<UpdateState.Available>(u.state.value)
    }

    @Test
    fun updateDownloadsChecksHandsOverAndQuits() = runBlocking<Unit> {
        val u = updater()
        u.check()
        u.accept()
        u.awaitState { it is UpdateState.Restarting }
        withTimeout(5_000) { while (quits == 0) kotlinx.coroutines.delay(10) }
        assertEquals(1, quits)
        assertEquals(1, stopped)
        val msi = File(updates, "CavChat-0.1.3-windows-x64.msi")
        assertTrue(payload.contentEquals(msi.readBytes()))
        val helper = spawned.single()
        assertEquals("777,4242", helper[helper.indexOf("-WaitPids") + 1])
        assertEquals(msi.path, helper[helper.indexOf("-Msi") + 1])
    }

    @Test
    fun aDownloadThatDoesNotMatchIsNotInstalled() = runBlocking<Unit> {
        manifestSha = "0".repeat(64)
        val u = updater()
        u.check()
        u.accept()
        val failed = assertIs<UpdateState.Failed>(u.awaitState { it is UpdateState.Failed })
        assertEquals(FailReason.Verification, failed.reason)
        assertEquals(0, quits)
        assertTrue(spawned.isEmpty())
        assertTrue(updates.listFiles().orEmpty().none { it.name.endsWith(".msi") || it.name.endsWith(".part") })
        // "Try again" goes again; the website is the other way
        u.openWebsite()
        assertEquals(listOf(DesktopUpdater.WEBSITE), opened)
        assertEquals("https://cavchat.bitlakelab.com", DesktopUpdater.WEBSITE)
        assertEquals(UpdateState.Idle, u.state.value)
    }

    @Test
    fun withoutAnInstallationToUpdateTheWebsiteIsTheWay() = runBlocking<Unit> {
        val u = updater(target = InstallTarget.Manual("not an installed app"))
        u.check()
        assertFalse(assertIs<UpdateState.Available>(u.state.value).canInstall)
        u.accept()
        assertEquals(listOf(DesktopUpdater.WEBSITE), opened)
        assertEquals(UpdateState.Idle, u.state.value)
        assertTrue(spawned.isEmpty())
    }

    @Test
    fun aFailedOrCancelledInstallIsReportedAtTheNextStart() = runBlocking<Unit> {
        updates.mkdirs()
        File(updates, UpdateInstaller.RESULT_FILE).writeText("failed:msi:1602\r\n")
        val u = updater()
        u.check()
        val failed = assertIs<UpdateState.Failed>(u.state.value)
        assertEquals(FailReason.Cancelled, failed.reason)
        assertEquals("0.1.3", failed.release?.version)
        assertFalse(File(updates, UpdateInstaller.RESULT_FILE).exists())
        // "Try again" installs it
        u.accept()
        u.awaitState { it is UpdateState.Restarting }
    }

    @Test
    fun anOkOutcomeIsNotShown() = runBlocking<Unit> {
        version = "0.1.2"
        updates.mkdirs()
        File(updates, UpdateInstaller.RESULT_FILE).writeText("ok\n")
        val u = updater()
        u.check()
        assertEquals(UpdateState.Idle, u.state.value)
        assertFalse(File(updates, UpdateInstaller.RESULT_FILE).exists())
    }

    @Test
    fun theFirstCheckTidiesTheUpdatesFolder() = runBlocking<Unit> {
        updates.mkdirs()
        listOf("CavChat-0.1.1-windows-x64.msi", "CavChat-0.1.3-windows-x64.msi", "x.part", "cavchat-update.ps1", UpdateInstaller.LOG_FILE, UpdateInstaller.MSI_LOG_FILE)
            .forEach { File(updates, it).writeText("x") }
        File(updates, "mount-abc").mkdirs()
        updater().check()
        assertEquals(
            listOf("CavChat-0.1.3-windows-x64.msi", UpdateInstaller.LOG_FILE, UpdateInstaller.MSI_LOG_FILE).sorted(),
            updates.list()!!.sorted(),
        )
    }

    @Test
    fun theInstallerOfTheRunningVersionIsRemoved() = runBlocking<Unit> {
        version = "0.1.2"
        updates.mkdirs()
        File(updates, "CavChat-0.1.2-windows-x64.msi").writeText("x")
        updater().check()
        assertEquals(UpdateState.Idle, updater().state.value)
        assertTrue(updates.list().orEmpty().isEmpty(), updates.list().orEmpty().joinToString())
    }

    @Test
    fun cancelStopsTheDownload() = runBlocking<Unit> {
        // big enough to report progress (every 256 KB) long before it ends
        val big = Random(5).nextBytes(4_000_000)
        val bigSha = MessageDigest.getInstance("SHA-256").digest(big).joinToString("") { "%02x".format(it) }
        val slow = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/f") { ex ->
                ex.sendResponseHeaders(200, big.size.toLong())
                runCatching { ex.responseBody.use { out -> for (i in big.indices step 65536) { out.write(big, i, minOf(65536, big.size - i)); out.flush(); Thread.sleep(100) } } }
            }
            start()
        }
        try {
            val u = DesktopUpdater(
                "0.1.2", "$base/m", "windows", InstallTarget.WindowsMsi(File("C:\\Program Files\\CavChat\\CavChat.exe")), updates, scope,
                installer = UpdateInstaller(updates, { _, _ -> CommandResult(0, "") }, { cmd, _ -> spawned += cmd }, pid = 777, env = emptyMap()),
                fetchManifest = {
                    """{"platforms":[{"id":"windows","kind":"desktop","status":"available","version":"0.1.3","url":"http://127.0.0.1:${slow.address.port}/f",
                        "file_name":"CavChat-0.1.3-windows-x64.msi","size":${big.size},"sha256":"$bigSha"}]}"""
                },
                stopRuntime = { stopped++; emptyList() },
                allowHttp = true, osArch = "amd64", ui = Dispatchers.Unconfined, log = {},
            ).apply { quit = { quits++ } }
            u.check()
            u.accept()
            u.awaitState { it is UpdateState.Downloading && it.received > 0 }
            u.cancel()
            assertEquals(UpdateState.Idle, u.state.value)
            kotlinx.coroutines.delay(500)
            assertEquals(UpdateState.Idle, u.state.value)
            assertTrue(spawned.isEmpty())
            assertEquals(0, quits)
            assertTrue(updates.listFiles().orEmpty().none { it.name.endsWith(".part") || it.name.endsWith(".msi") }, updates.list().orEmpty().joinToString())
        } finally {
            slow.stop(0)
        }
    }

    @Test
    fun scriptedRunsCanAcceptByThemselves() = runBlocking<Unit> {
        val u = updater(autoAccept = 50.milliseconds)
        u.check()
        u.awaitState { it is UpdateState.Restarting }
        withTimeout(5_000) { while (quits == 0) kotlinx.coroutines.delay(10) }
    }
}
