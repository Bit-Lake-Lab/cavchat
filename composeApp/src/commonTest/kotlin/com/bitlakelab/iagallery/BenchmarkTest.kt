package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.catalog.CatalogEntry
import com.bitlakelab.iagallery.engine.DemoMeshClient
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkPrompts
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkResult
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkRunner
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkSettings
import com.bitlakelab.iagallery.feature.benchmark.BenchmarkStore
import com.bitlakelab.iagallery.feature.benchmark.Sha256
import com.bitlakelab.iagallery.feature.benchmark.Stat
import com.bitlakelab.iagallery.platform.Files
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BenchmarkTest {
    @Test
    fun sha256MatchesKnownDigests() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".encodeToByteArray()))
        // two blocks
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
    }

    @Test
    fun launchKeysBecomeSettings() {
        val s = BenchmarkSettings.fromLaunch(
            mapOf(
                "bench-backend" to "CPU", "bench-prefill" to "128, 512,1024", "bench-decode" to "64",
                "bench-runs" to "5", "bench-warmup" to "1", "bench-reload" to "0", "bench-exit" to "1",
                "bench-id" to "run-1/../x", "bench-threads" to "4",
            ),
            modelId = "gemma-4-e2b-it",
        )
        assertEquals("gemma-4-e2b-it", s.model)
        assertEquals("cpu", s.backend)
        assertEquals(listOf(128, 512, 1024), s.prefill)
        assertEquals(64, s.decode)
        assertEquals(5, s.runs)
        assertEquals(1, s.warmup)
        assertEquals(false, s.reload)
        assertEquals(true, s.exit)
        assertEquals("run-1..x", s.id)
        assertEquals(mapOf("sessions" to "0"), s.ensureOptions().engineArgs)
        assertEquals(4, s.ensureOptions().threads)
        // defaults
        val d = BenchmarkSettings.fromLaunch(emptyMap(), null)
        assertEquals(listOf(128), d.prefill)
        assertEquals("gpu", d.backend)
        assertEquals(true, d.reload)
        assertEquals(false, d.exit)
    }

    @Test
    fun theBundledPromptsAreTheSharedOnes() {
        // the manifest's digests (benchmarks/prompts/manifest.json), of the text without the final newline
        val expected = mapOf(
            128 to "97df735fab2cb078814643bd0c872cc3a63059c92218e697e0b9fbd7e244aab6",
            512 to "88552e0d3aa5f2335be1bd45048b122c01eb0aa75341dcaf22b17226853ae15a",
            1024 to "07fbe52596ef9289668d8f40a75d731d0e07d1f30d6440825506472c10c4e8ec",
        )
        val dir = "src/commonMain/composeResources/"
        if (!Files.exists(dir + BenchmarkPrompts.PASSAGE)) return // not run from the module's folder
        runTest {
            expected.forEach { (n, sha) ->
                val p = BenchmarkPrompts.load(n) { Files.readBytes(dir + it)!! }
                assertTrue(p.exact)
                assertEquals(sha, p.sha256, "p$n")
            }
            val approx = BenchmarkPrompts.load(256) { Files.readBytes(dir + it)!! }
            assertTrue(!approx.exact && approx.text.endsWith(BenchmarkPrompts.INSTRUCTION))
            // about 4.7 characters a token, between the 128 and 512 prompts
            assertTrue(approx.text.length in 900..1500, "${approx.text.length}")
        }
    }

    @Test
    fun statsAreOverTheMeasuredRuns() {
        val s = Stat.of(listOf(3.0, 1.0, 2.0, 10.0))!!
        assertEquals(2.5, s.median)
        assertEquals(4.0, s.avg)
        assertEquals(1.0, s.min)
        assertEquals(10.0, s.max)
    }

    @Test
    fun aRunMeasuresEveryLengthAndIsSavedWhole() = runTest {
        val platform = TestPlatform()
        val client = DemoMeshClient(null, tokenDelayMs = 0, stepDelayMs = 0)
        val entry = CatalogEntry(id = "m", displayName = "Model", model = "m@v1", capabilities = listOf("text"), tasks = listOf("llm_chat"))
        val settings = BenchmarkSettings(model = "m", backend = "cpu", prefill = listOf(128, 300), decode = 16, runs = 2, warmup = 1, reload = true)
        val prompts = listOf(
            BenchmarkPrompts.approximate(128, "word ".repeat(400)),
            BenchmarkPrompts.approximate(300, "word ".repeat(400)),
        )
        val store = BenchmarkStore(platform)
        val progress = BenchmarkRunner(client, platform).run(entry, settings, prompts, "t1").toList()
        progress.forEach { store.save(it.result) }
        val last = progress.last()
        assertEquals(last.total, last.done)
        val r = last.result
        assertEquals(BenchmarkResult.STATUS_DONE, r.status)
        assertNotNull(r.prepare)
        assertEquals(listOf(128, 300), r.results.map { it.prefillTokens })
        r.results.forEach { l ->
            assertEquals(3, l.runs.size)
            assertEquals(1, l.runs.count { it.warmup })
            assertTrue(l.runs.all { it.load != null }, "a load before every run")
            assertEquals(2, l.summary.getValue("decode_tps").n)
        }
        // one file per run plus latest.json, both whole; the JSON uses snake_case
        val text = Files.readText(Files.join(store.dir, "t1.json"))!!
        assertTrue("\"prefill_tps\"" in text && "\"started_at\"" in text && "\"wall_decode_tps\"" in text)
        assertEquals(text, Files.readText(Files.join(store.dir, BenchmarkStore.LATEST)))
        assertEquals(listOf("t1"), store.list().map { it.id })
        assertEquals(BenchmarkResult.STATUS_DONE, store.read("t1.json")!!.status)
    }
}
