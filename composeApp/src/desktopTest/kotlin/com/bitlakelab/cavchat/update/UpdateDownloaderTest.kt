package com.bitlakelab.cavchat.update

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Downloads from a server on this computer: checks, redirects, failures, reuse and cancelling. */
class UpdateDownloaderTest {
    private val payload = Random(7).nextBytes(1_500_000)
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val hits = AtomicInteger()
    private val dir: File = Files.createTempDirectory("cavchat-update-test").toFile()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/file") { ex ->
            hits.incrementAndGet()
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        createContext("/redirect") { ex ->
            ex.responseHeaders.add("Location", "/file")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        createContext("/missing") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        createContext("/slow") { ex ->
            ex.sendResponseHeaders(200, payload.size.toLong())
            runCatching {
                ex.responseBody.use { out ->
                    var i = 0
                    while (i < payload.size) {
                        out.write(payload, i, minOf(65536, payload.size - i)); out.flush()
                        i += 65536
                        Thread.sleep(100)
                    }
                }
            }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    private fun release(path: String = "/file", size: Long = payload.size.toLong(), sha256: String = sha) =
        DesktopRelease("linux", "9.9.9", "$base$path", "CavChat-9.9.9-linux-amd64.deb", size, sha256)

    @AfterTest
    fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    @Test
    fun keepsAFileThatMatchesTheManifest() = runBlocking<Unit> {
        val progress = mutableListOf<Long>()
        val file = UpdateDownloader().download(release(), dir) { received, total -> progress += received; assertEquals(payload.size.toLong(), total) }
        assertEquals(File(dir, "CavChat-9.9.9-linux-amd64.deb"), file)
        assertTrue(payload.contentEquals(file.readBytes()))
        assertEquals(payload.size.toLong(), progress.last())
        assertEquals(progress.sorted(), progress)
        assertFalse(File(dir, "CavChat-9.9.9-linux-amd64.deb.part").exists())
        assertTrue(UpdateVerify.matches(file, payload.size.toLong(), sha.uppercase()))
    }

    @Test
    fun followsTheApisRedirect() = runBlocking<Unit> {
        val file = UpdateDownloader().download(release("/redirect"), dir)
        assertEquals(sha, UpdateVerify.sha256(file))
    }

    @Test
    fun aWrongChecksumKeepsNothing() = runBlocking<Unit> {
        val e = assertFailsWith<UpdateDownloadException> { UpdateDownloader().download(release(sha256 = "0".repeat(64)), dir) }
        assertEquals(UpdateDownloadException.Reason.Verification, e.reason)
        assertTrue(dir.listFiles().orEmpty().isEmpty(), dir.list().orEmpty().joinToString())
    }

    @Test
    fun aWrongSizeKeepsNothing() = runBlocking<Unit> {
        val bigger = assertFailsWith<UpdateDownloadException> { UpdateDownloader().download(release(size = payload.size + 1L), dir) }
        assertEquals(UpdateDownloadException.Reason.Verification, bigger.reason)
        val smaller = assertFailsWith<UpdateDownloadException> { UpdateDownloader().download(release(size = payload.size - 1L), dir) }
        assertEquals(UpdateDownloadException.Reason.Verification, smaller.reason)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun serverErrorsAreNetworkFailures() = runBlocking<Unit> {
        assertEquals(
            UpdateDownloadException.Reason.Network,
            assertFailsWith<UpdateDownloadException> { UpdateDownloader().download(release("/missing"), dir) }.reason,
        )
        server.stop(0)
        assertEquals(
            UpdateDownloadException.Reason.Network,
            assertFailsWith<UpdateDownloadException> { UpdateDownloader().download(release(), dir) }.reason,
        )
    }

    @Test
    fun aDownloadAlreadyThereIsUsedAgain() = runBlocking<Unit> {
        UpdateDownloader().download(release(), dir)
        assertEquals(1, hits.get())
        UpdateDownloader().download(release(), dir)
        assertEquals(1, hits.get())
        // one that no longer matches is fetched again
        File(dir, "CavChat-9.9.9-linux-amd64.deb").appendBytes(byteArrayOf(1))
        UpdateDownloader().download(release(), dir)
        assertEquals(2, hits.get())
    }

    @Test
    fun cancellingStopsAndRemovesThePartialFile() = runBlocking<Unit> {
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = async(Dispatchers.Default) {
            UpdateDownloader().download(release("/slow"), dir) { received, _ -> if (received > 0) started.complete(Unit) }
        }
        started.await()
        delay(100)
        job.cancel()
        assertFailsWith<CancellationException> { job.await() }
        // the transfer's thread notices the closed stream right away
        repeat(50) { if (dir.listFiles().orEmpty().isEmpty()) return@runBlocking; delay(20) }
        assertTrue(dir.listFiles().orEmpty().isEmpty(), dir.list().orEmpty().joinToString())
    }
}
