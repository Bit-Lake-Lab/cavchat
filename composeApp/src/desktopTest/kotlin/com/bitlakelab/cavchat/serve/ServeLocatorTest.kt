package com.bitlakelab.cavchat.serve

import com.bitlakelab.cavchat.engine.serve.LaunchedServe
import com.bitlakelab.cavchat.engine.serve.MeshBinary
import com.bitlakelab.cavchat.engine.serve.ServeEndpoint
import com.bitlakelab.cavchat.engine.serve.ServeLauncher
import com.bitlakelab.cavchat.engine.serve.ServeLocator
import com.bitlakelab.cavchat.engine.serve.SharedRuntime
import com.bitlakelab.cavchat.engine.serve.serveHttpClient
import com.bitlakelab.cavs.mesh.CavsMeshException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Starts "serve" by running [onLaunch] (which may write a state file) instead of a process. */
private class FakeLauncher(
    val onStop: (Long) -> Unit = {},
    val onLaunch: (List<String>) -> Int? = { null },
) : ServeLauncher {
    val launches = mutableListOf<List<String>>()
    val stops = mutableListOf<Long>()
    override fun launch(binary: File, args: List<String>, log: File): LaunchedServe {
        launches += args
        val code = onLaunch(args)
        return object : LaunchedServe { override val exitCode: Int? = code }
    }
    override fun stop(pid: Long) {
        stops += pid
        onStop(pid)
    }
}

class ServeLocatorTest {
    private val folder = Files.createTempDirectory("cavchat-runtime").toFile()
    private val http = serveHttpClient()
    private val serves = mutableListOf<FakeServe>()
    private val own = MeshBinary(File("/nonexistent/cavs-mesh"), "0.7.0", api = 1)

    private fun serve(api: Int = 1, version: String = "0.7.0") = FakeServe(api = api, version = version).also {
        it.status = """{"api":$api,"version":"$version","resident":[],"loading":null,"pulls":[],"streams":0}"""
        serves += it
    }

    private fun locator(launcher: ServeLauncher, binary: MeshBinary? = own) = ServeLocator(
        folder, { binary }, http, launcher, startTimeout = 5.seconds, stopTimeout = 2.seconds, poll = 20.milliseconds, log = {},
    )

    @AfterTest
    fun tearDown() {
        serves.forEach { it.close() }
        folder.deleteRecursively()
    }

    @Test
    fun aLiveServeIsUsedAsItIs() = runBlocking {
        val live = serve()
        live.writeState(folder)
        val launcher = FakeLauncher()
        val e = locator(launcher).endpoint()
        assertEquals(live.url, e.url)
        assertEquals(live.token, e.token)
        assertEquals(1, e.api)
        assertTrue(launcher.launches.isEmpty())
    }

    @Test
    fun noServeStartsOneWithTheSharedFlags() = runBlocking {
        val next = serve()
        File(folder, SharedRuntime.CONFIG_FILE).writeText("""{"source": "http://127.0.0.1:8787"}""")
        // a state file left by a serve that died: not taken for one
        File(folder, "serve.json").writeText("""{"pid":1,"url":"http://127.0.0.1:9","token":"t","version":"0.6.0"}""")
        Thread.sleep(20)
        val launcher = FakeLauncher { next.writeState(folder); null }
        val e = locator(launcher).endpoint()
        assertEquals(next.url, e.url)
        val args = launcher.launches.single()
        assertEquals(
            listOf(
                "serve", "--source", "http://127.0.0.1:8787", "--data-dir", folder.path,
                "--state-file", File(folder, "serve.json").path, "--listen", "127.0.0.1:0", "--api-token", args[10],
                "--require", "signed-by d95b26a0d020f7c6bd71959bbaa08a28b90fbb3fabb1e9a18c8e1e48e4edb57c",
                "--catalog-key", "cavchat/catalog.json", "--idle-exit", "900",
            ),
            args,
        )
        assertTrue(args[10].length >= 43, "32 random bytes")
    }

    @Test
    fun aServeWithModelSourcesIsGivenTheConfiguredCatalog() = runBlocking {
        File(folder, SharedRuntime.CONFIG_FILE).writeText("""{"source": "http://127.0.0.1:8787", "catalog": "http://127.0.0.1:8788/v1/models/catalog"}""")
        val sources = own.copy(features = setOf("sources"))
        val next = serve()
        Thread.sleep(20)
        val launcher = FakeLauncher { next.writeState(folder); null }
        locator(launcher, sources).endpoint()
        val args = launcher.launches.single()
        assertEquals(listOf("--catalog", "http://127.0.0.1:8788/v1/models/catalog"), args.takeLast(2))
        assertEquals("http://127.0.0.1:8787", args[args.indexOf("--source") + 1])
    }

    @Test
    fun aServeWithoutModelSourcesIsNotGivenACatalog() = runBlocking {
        File(folder, SharedRuntime.CONFIG_FILE).writeText("""{"catalog": "http://127.0.0.1:8788/v1/models/catalog"}""")
        val next = serve()
        Thread.sleep(20)
        val launcher = FakeLauncher { next.writeState(folder); null }
        locator(launcher).endpoint()
        val args = launcher.launches.single()
        assertFalse("--catalog" in args)
        // without a source in config.json: the built-in one
        assertEquals(SharedRuntime.DEFAULT_SOURCE, args[args.indexOf("--source") + 1])
    }

    @Test
    fun anOlderIdleServeIsReplaced() = runBlocking {
        val old = serve(api = 0, version = "0.6.0")
        old.status = """{"version":"0.6.0","loaded_model":null,"loading":null,"device":null,"pulls":[]}"""
        old.writeState(folder, pid = 4242, withApi = false)
        val next = serve()
        Thread.sleep(20)
        val launcher = FakeLauncher(onStop = { old.close() }) { next.writeState(folder); null }
        val e = locator(launcher).endpoint()
        assertEquals(listOf(4242L), launcher.stops)
        assertEquals(next.url, e.url)
        assertEquals(1, e.api)
    }

    @Test
    fun anOlderBusyServeIsUsedAndUpgradedOnceIdle() = runBlocking {
        val old = serve(api = 0, version = "0.6.0")
        old.status = """{"version":"0.6.0","loaded_model":"m","loading":null,"pulls":[{"model":"m","phase":"downloading","bytes_done":1,"bytes_total":9}]}"""
        old.writeState(folder, pid = 4242, withApi = false)
        val next = serve()
        val launcher = FakeLauncher(onStop = { old.close() }) { next.writeState(folder); null }
        val l = locator(launcher)
        val e = l.endpoint()
        assertEquals(old.url, e.url)
        assertEquals(0, e.api)
        assertTrue(l.degraded)
        assertTrue(launcher.launches.isEmpty() && launcher.stops.isEmpty())
        // the download ended
        old.status = """{"version":"0.6.0","loaded_model":"m","loading":null,"pulls":[]}"""
        Thread.sleep(20)
        assertEquals(next.url, l.upgrade().url)
        assertEquals(listOf(4242L), launcher.stops)
        assertFalse(l.degraded)
    }

    @Test
    fun aNewerServeIsNeverDowngraded() = runBlocking {
        val newer = serve(api = 2, version = "0.9.0")
        newer.writeState(folder)
        val launcher = FakeLauncher()
        val e = locator(launcher).endpoint()
        assertEquals(newer.url, e.url)
        assertEquals(2, e.api)
        assertTrue(launcher.stops.isEmpty() && launcher.launches.isEmpty())
    }

    @Test
    fun anIdleServeWithoutModelSourcesIsReplacedByOneWithThem() = runBlocking {
        // an older build at the same level, started before this app was updated
        val old = serve()
        old.writeState(folder, pid = 4242)
        val next = serve()
        next.status = """{"api":1,"version":"0.7.0","features":["sources"],"loading":null,"pulls":[],"streams":0}"""
        Thread.sleep(20)
        val launcher = FakeLauncher(onStop = { old.close() }) { next.writeState(folder); null }
        val e = locator(launcher, own.copy(features = setOf("sources"))).endpoint()
        assertEquals(listOf(4242L), launcher.stops)
        assertEquals(next.url, e.url)
    }

    @Test
    fun aBusyServeWithoutModelSourcesIsUsedAsItIs() = runBlocking {
        val old = serve()
        old.status = """{"api":1,"version":"0.7.0","loading":null,"pulls":[],"streams":1}"""
        old.writeState(folder, pid = 4242)
        val launcher = FakeLauncher()
        val l = locator(launcher, own.copy(features = setOf("sources")))
        assertEquals(old.url, l.endpoint().url)
        assertFalse(l.degraded)
        assertTrue(launcher.stops.isEmpty() && launcher.launches.isEmpty())
    }

    @Test
    fun aServeWithTheFeaturesOrANewerLevelIsKept() = runBlocking {
        val same = serve()
        same.status = """{"api":1,"version":"0.7.0","features":["sources"],"loading":null,"pulls":[],"streams":0}"""
        same.writeState(folder)
        val launcher = FakeLauncher()
        assertEquals(same.url, locator(launcher, own.copy(features = setOf("sources"))).endpoint().url)
        // a higher level without the feature: never downgraded for it
        val newer = serve(api = 2, version = "0.9.0")
        newer.writeState(folder)
        assertEquals(newer.url, locator(launcher, own.copy(features = setOf("sources"))).endpoint().url)
        assertTrue(launcher.stops.isEmpty() && launcher.launches.isEmpty())
    }

    @Test
    fun anOlderServeIsKeptWhenThisAppsBinaryIsNoNewer() = runBlocking {
        val old = serve(api = 0, version = "0.6.0")
        old.status = """{"version":"0.6.0","loading":null,"pulls":[]}"""
        old.writeState(folder, withApi = false)
        val launcher = FakeLauncher()
        val e = locator(launcher, own.copy(api = 0, version = "0.6.0")).endpoint()
        assertEquals(old.url, e.url)
        assertTrue(launcher.stops.isEmpty() && launcher.launches.isEmpty())
    }

    /** This app's binary with model sources, at [version]. */
    private fun ownAt(version: String) = own.copy(version = version, features = setOf("sources"))

    /** A live serve of API 1 with model sources at [version], busy with [streams] requests. */
    private fun sourcesServe(version: String, streams: Int = 0) = serve(version = version).also {
        it.status = """{"api":1,"version":"$version","features":["sources"],"resident":[],"loading":null,"pulls":[],"streams":$streams}"""
    }

    @Test
    fun anIdleServeOfAnOlderVersionIsReplaced() = runBlocking {
        // the app was updated to 0.8.2 while the 0.8.1 it started before kept running
        val old = sourcesServe("0.8.1")
        old.writeState(folder, pid = 4242)
        val next = sourcesServe("0.8.2")
        Thread.sleep(20)
        val launcher = FakeLauncher(onStop = { old.close() }) { next.writeState(folder); null }
        val e = locator(launcher, ownAt("0.8.2")).endpoint()
        assertEquals(listOf(4242L), launcher.stops)
        assertEquals(1, launcher.launches.size)
        assertEquals(next.url, e.url)
    }

    @Test
    fun aBusyServeOfAnOlderVersionIsUsedAsItIs() = runBlocking {
        val old = sourcesServe("0.8.1", streams = 1)
        old.writeState(folder, pid = 4242)
        val launcher = FakeLauncher()
        val l = locator(launcher, ownAt("0.8.2"))
        assertEquals(old.url, l.endpoint().url)
        assertFalse(l.degraded)
        assertTrue(launcher.stops.isEmpty() && launcher.launches.isEmpty())
    }

    @Test
    fun aServeOfTheSameOrANewerVersionIsUsed() = runBlocking {
        val launcher = FakeLauncher()
        val same = sourcesServe("0.8.2")
        same.writeState(folder, pid = 4242)
        assertEquals(same.url, locator(launcher, ownAt("0.8.2")).endpoint().url)
        // an app with an older binary uses the newer serve: the two never take turns
        val newer = sourcesServe("0.9.0")
        newer.writeState(folder, pid = 4343)
        assertEquals(newer.url, locator(launcher, ownAt("0.8.2")).endpoint().url)
        val release = sourcesServe("0.9.0")
        release.writeState(folder, pid = 4444)
        assertEquals(release.url, locator(launcher, ownAt("0.9.0-rc.1")).endpoint().url)
        assertTrue(launcher.stops.isEmpty() && launcher.launches.isEmpty())
    }

    @Test
    fun aVersionThatDoesNotParseIsNeverReplaced() = runBlocking {
        val launcher = FakeLauncher()
        for (live in listOf("dev", "0.8", "v0.8.1", "")) {
            val s = sourcesServe(live)
            s.writeState(folder, pid = 4242)
            assertEquals(s.url, locator(launcher, ownAt("0.8.2")).endpoint().url, live)
        }
        // nor by a binary whose own version does not parse (CAVCHAT_MESH_BIN without a pin)
        val old = sourcesServe("0.8.1")
        old.writeState(folder, pid = 4242)
        assertEquals(old.url, locator(launcher, ownAt("dev")).endpoint().url)
        assertTrue(launcher.stops.isEmpty() && launcher.launches.isEmpty())
    }

    @Test
    fun reconnectAppliesTheVersionRuleAgain() = runBlocking {
        val old = sourcesServe("0.8.1", streams = 1)
        old.writeState(folder, pid = 4242)
        val next = sourcesServe("0.8.2")
        val launcher = FakeLauncher(onStop = { old.close() }) { next.writeState(folder); null }
        val l = locator(launcher, ownAt("0.8.2"))
        val e = l.endpoint()
        assertEquals(old.url, e.url)
        // its answer ended, and the app attaches again
        old.status = old.status.replace("\"streams\":1", "\"streams\":0")
        Thread.sleep(20)
        assertEquals(next.url, l.reconnect(e).url)
        assertEquals(listOf(4242L), launcher.stops)
    }

    @Test
    fun versionsCompareAsSemanticVersions() {
        fun older(a: String, b: String) = (ServeLocator.compareVersions(a, b) ?: 0) < 0
        assertTrue(older("0.8.1", "0.8.2"))
        assertTrue(older("0.8.9", "0.10.0"))
        assertTrue(older("0.9.0-rc.1", "0.9.0"))
        assertTrue(older("1.0.0-alpha", "1.0.0-alpha.1"))
        assertTrue(older("1.0.0-alpha.1", "1.0.0-alpha.beta"))
        assertTrue(older("1.0.0-beta.2", "1.0.0-beta.11"))
        assertEquals(0, ServeLocator.compareVersions("0.8.2+a2c56f6", "0.8.2"))
        assertTrue(ServeLocator.compareVersions("0.10.0", "0.9.9")!! > 0)
        for (bad in listOf("dev", "unknown", "0.8", "v0.8.1", "01.2.3", "", null)) {
            assertEquals(null, ServeLocator.compareVersions(bad, "0.8.2"), bad)
            assertEquals(null, ServeLocator.compareVersions("0.8.2", bad), bad)
        }
    }

    @Test
    fun aSecondServeThatFindsTheFirstExitsZero() = runBlocking {
        val first = serve()
        // another app started serve meanwhile: ours prints its address and exits 0, the state file untouched
        val launcher = FakeLauncher { first.writeState(folder); 0 }
        assertEquals(first.url, locator(launcher).endpoint().url)
    }

    @Test
    fun aServeThatFailsToStartSaysWhereItsLogIs() = runBlocking {
        val e = assertFailsWith<CavsMeshException> { locator(FakeLauncher { 2 }).endpoint() }
        assertEquals("runtime_failed", e.code)
        assertTrue(e.message!!.contains("serve.log"))
        val missing = assertFailsWith<CavsMeshException> { locator(FakeLauncher(), binary = null).endpoint() }
        assertEquals("runtime_missing", missing.code)
    }

    @Test
    fun reconnectFindsTheNextServe() = runBlocking {
        val first = serve()
        first.writeState(folder)
        val second = serve()
        val launcher = FakeLauncher { second.writeState(folder); null }
        val l = locator(launcher)
        val e = l.endpoint()
        first.close()
        File(folder, "serve.json").delete()
        Thread.sleep(20)
        assertEquals(second.url, l.reconnect(e).url)
        // a stale failure does not throw away the serve found since
        assertEquals(second.url, l.reconnect(e).url)
        assertEquals(1, launcher.launches.size)
    }

    @Test
    fun idleAsBothAppsTellIt() {
        fun idle(s: String) = ServeLocator.isIdle(Json.parseToJsonElement(s) as JsonObject)
        assertTrue(idle("""{"api":1,"pulls":[],"loading":null,"streams":0}"""))
        assertFalse(idle("""{"api":1,"pulls":[],"loading":null,"streams":1}"""))
        assertFalse(idle("""{"api":1,"pulls":[],"loading":"gemma-4-e4b-it","streams":0}"""))
        assertFalse(idle("""{"api":1,"pulls":[{"model":"m"}],"loading":null,"streams":0}"""))
        // API 0 has no streams
        assertTrue(idle("""{"pulls":[],"loading":null}"""))
        assertFalse(idle("""{"pulls":[],"loading":"m"}"""))
    }

    @Test
    fun theSharedFolderAndItsSource() {
        val env = mutableMapOf<String, String>()
        assertEquals(File("/home/u/.local/share/cavchat/runtime"), SharedRuntime.folder(env::get, "Linux", "/home/u"))
        assertEquals(File("/Users/u/.local/share/cavchat/runtime"), SharedRuntime.folder(env::get, "Mac OS X", "/Users/u"))
        env["XDG_DATA_HOME"] = "/data"
        assertEquals(File("/data/cavchat/runtime"), SharedRuntime.folder(env::get, "Mac OS X", "/Users/u"))
        env["CAVCHAT_RUNTIME_DIR"] = "/elsewhere"
        assertEquals(File("/elsewhere"), SharedRuntime.folder(env::get, "Linux", "/home/u"))
        env.clear()
        env["USERPROFILE"] = "C:\\Users\\u"
        assertTrue(SharedRuntime.folder(env::get, "Windows 11", "C:\\x").path.replace('\\', '/').endsWith(".local/share/cavchat/runtime"))

        assertEquals(SharedRuntime.DEFAULT_SOURCE, SharedRuntime.source(folder))
        File(folder, "config.json").writeText("""{"source":"  http://127.0.0.1:8787 "}""")
        assertEquals("http://127.0.0.1:8787", SharedRuntime.source(folder))
        File(folder, "config.json").writeText("not json")
        assertEquals(SharedRuntime.DEFAULT_SOURCE, SharedRuntime.source(folder))
    }

    @Test
    fun stateFiles() {
        assertEquals(ServeEndpoint("http://127.0.0.1:1", "t", "0.6.0", 0, 7), ServeEndpoint.parse("""{"pid":7,"url":"http://127.0.0.1:1/","token":"t","version":"0.6.0"}"""))
        assertEquals(1, ServeEndpoint.parse("""{"url":"http://x","token":"t","api":1}""")!!.api)
        assertEquals(null, ServeEndpoint.parse("""{"url":"http://x"}"""))
        assertEquals(null, ServeEndpoint.parse("garbage"))
    }
}
