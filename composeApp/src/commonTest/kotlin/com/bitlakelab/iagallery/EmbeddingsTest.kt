package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.feature.embed.Chunker
import com.bitlakelab.iagallery.feature.embed.EmbeddingIndex
import com.bitlakelab.iagallery.feature.embed.IndexItem
import com.bitlakelab.iagallery.feature.embed.cosine
import com.bitlakelab.iagallery.platform.VideoFrames
import com.bitlakelab.iagallery.ui.embed.DocsRag
import com.bitlakelab.iagallery.ui.embed.SourceDoc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmbeddingsTest {
    @Test
    fun cosineOfVectors() {
        assertEquals(1f, cosine(floatArrayOf(1f, 2f, 3f), floatArrayOf(2f, 4f, 6f)), 1e-6f)
        assertEquals(0f, cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-6f)
        assertEquals(-1f, cosine(floatArrayOf(1f, 1f), floatArrayOf(-1f, -1f)), 1e-6f)
        assertEquals(0f, cosine(floatArrayOf(0f, 0f), floatArrayOf(1f, 1f)))
    }

    @Test
    fun theIndexRanksAndForgetsAnotherModelsVectors() {
        val dir = TestPlatform().dataDir
        val index = EmbeddingIndex(dir, "test-index")
        index.clear()
        index.add("m1", listOf(IndexItem("a", "east", vector = listOf(1f, 0f)), IndexItem("b", "north", vector = listOf(0f, 1f)), IndexItem("c", "north-east", vector = listOf(1f, 1f))))
        assertEquals(listOf("b", "c", "a"), index.search(floatArrayOf(0.1f, 1f)).map { it.item.id })
        assertEquals(listOf("a"), index.search(floatArrayOf(1f, 0f), limit = 1).map { it.item.id })
        // kept on disk
        assertEquals(3, EmbeddingIndex(dir, "test-index").items.size)
        // vectors of another model are not comparable: adding with it starts over
        index.add("m2", listOf(IndexItem("d", "x", vector = listOf(1f, 0f, 0f))))
        assertEquals(listOf("d"), EmbeddingIndex(dir, "test-index").items.map { it.id })
        assertEquals("m2", index.model)
        // a change of model embeds what is kept again
        kotlinx.coroutines.test.runTest {
            assertEquals(0, index.ensureModel("m2") { floatArrayOf(9f) })
            assertEquals(1, index.ensureModel("m3") { floatArrayOf(0f, 0f, 1f) })
        }
        assertEquals(listOf(0f, 0f, 1f), EmbeddingIndex(dir, "test-index").items.single().vector)
        index.clear()
    }

    @Test
    fun documentsAreSplitIntoPassagesUnderTheirHeadings() {
        val long = (1..60).joinToString(" ") { "Sentence number $it is here." }
        val chunks = Chunker.chunks(long, size = 300, overlap = 60)
        assertTrue(chunks.size > 4, "${chunks.size} chunks")
        assertTrue(chunks.all { it.length <= 300 })
        // every sentence is in some passage
        (1..60).forEach { n -> assertTrue(chunks.any { "Sentence number $n is here." in it }, "sentence $n") }
        assertEquals(listOf("short"), Chunker.chunks("short"))

        val doc = SourceDoc("levels.md", "Biosafety levels", "# Biosafety levels\n\nIntro text.\n\n## BSL-1\n\nOpen bench.\n\n## BSL-2\n\nCabinets.\n")
        assertEquals("Biosafety levels", DocsRag.title(doc.name, doc.text))
        assertEquals("notes", DocsRag.title("notes.txt", "no heading"))
        val passages = DocsRag.passages(doc)
        assertEquals(listOf("Biosafety levels", "Biosafety levels: BSL-1", "Biosafety levels: BSL-2"), passages.map { it.first })
        assertEquals("Open bench.", passages[1].second)
        val prompt = DocsRag.prompt("Where?", listOf(IndexItem("1", "Biosafety levels: BSL-1", text = "Open bench.", vector = emptyList())))
        assertTrue("[1] (Biosafety levels: BSL-1) Open bench." in prompt && prompt.endsWith("Question: Where?"), prompt)
    }

    @Test
    fun videoStillsAreSpreadOverTheVideo() {
        assertEquals(listOf(500L, 1500L, 2500L), VideoFrames.times(3000, 1000, 120))
        // a long video: no more than the maximum, spread over all of it
        val long = VideoFrames.times(600_000, 1000, 120)
        assertEquals(120, long.size)
        assertTrue(long.last() > 590_000)
        assertEquals(listOf(0L), VideoFrames.times(0, 1000, 10))
        assertEquals(listOf(100L), VideoFrames.times(200, 1000, 10))
    }
}

class DecisionMathTest {
    @Test
    fun similaritiesBecomeShares() {
        val p = com.bitlakelab.iagallery.ui.embed.DecisionMath.probabilities(listOf(0.60f, 0.58f, 0.50f))
        assertEquals(1f, p.sum(), 1e-5f)
        assertTrue(p[0] > p[1] && p[1] > p[2])
        // a difference of one temperature is a factor e
        assertEquals(kotlin.math.E.toFloat(), p[0] / p[1], 1e-3f)
        assertEquals(listOf(0.5f, 0.5f), com.bitlakelab.iagallery.ui.embed.DecisionMath.probabilities(listOf(0.3f, 0.3f)))
        assertEquals(3.5f, com.bitlakelab.iagallery.ui.embed.DecisionMath.expected(listOf("3", "4"), listOf(0.5f, 0.5f)))
        assertEquals(null, com.bitlakelab.iagallery.ui.embed.DecisionMath.expected(listOf("Yes", "No"), listOf(0.5f, 0.5f)))
    }
}

class MomentsTest {
    private fun hit(source: String, at: Long, score: Float) =
        com.bitlakelab.iagallery.feature.embed.Hit(IndexItem("$source$at", "$source $at", atMs = at, source = source, vector = emptyList()), score)

    @Test
    fun neighbouringStillsMakeOneMoment() {
        val m = com.bitlakelab.iagallery.ui.embed.Moments.merge(
            listOf(
                hit("a", 7000, 0.77f), hit("a", 6000, 0.76f), hit("a", 8000, 0.75f), hit("a", 1000, 0.65f), hit("b", 7000, 0.70f), hit("a", 0, 0.64f),
                // next to the first moment but another scene: left out
                hit("a", 9000, 0.60f),
            ),
        )
        assertEquals(listOf(Triple("a", 6000L, 8000L), Triple("b", 7000L, 7000L), Triple("a", 0L, 1000L)), m.map { Triple(it.source, it.startMs, it.endMs) })
        assertEquals(0.77f, m.first().best.score)
        assertEquals(1, com.bitlakelab.iagallery.ui.embed.Moments.merge(listOf(hit("a", 0, 1f), hit("a", 10_000, 0.5f)), limit = 1).size)
    }
}
