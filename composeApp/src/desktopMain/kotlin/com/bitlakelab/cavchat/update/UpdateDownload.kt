package com.bitlakelab.cavchat.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration

/** Why a download was not kept. */
class UpdateDownloadException(val reason: Reason, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Reason {
        /** No connection, a server error, a broken transfer. */
        Network,
        /** The file is not the size or the sha256 the manifest lists. */
        Verification,
    }
}

/** The size and sha256 a file must have to be installed. */
object UpdateVerify {
    fun sha256(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 20)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
        hex(digest.digest())
    }

    /** Whether [file] is [size] bytes with the sha256 [sha256] (hex, any case). */
    fun matches(file: File, size: Long, sha256: String): Boolean =
        file.isFile && file.length() == size && sha256(file).equals(sha256, ignoreCase = true)

    internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}

/**
 * Downloads a release's installer into a folder of the app's data (`updates/`): to
 * `<file>.part` first, hashed as it is written, and renamed to its name only when its size and
 * sha256 are the manifest's. A file already there that matches is used again (an update the user
 * put off after downloading it, or one Windows was not allowed to install). Cancelling the
 * coroutine stops the transfer at once and deletes the partial file.
 */
class UpdateDownloader(
    private val http: HttpClient = HttpClient.newBuilder()
        // the API answers with a redirect to the bucket; never from https down to http
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(15))
        .build(),
) {
    /** Where [release]'s installer goes in [dir]. */
    fun target(dir: File, release: DesktopRelease): File = File(dir, release.fileName)

    suspend fun download(release: DesktopRelease, dir: File, onProgress: (received: Long, total: Long) -> Unit = { _, _ -> }): File =
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val dest = target(dir, release)
            if (UpdateVerify.matches(dest, release.size, release.sha256)) {
                onProgress(release.size, release.size)
                return@withContext dest
            }
            dest.delete()
            val part = File(dir, release.fileName + ".part")
            part.delete()
            val request = HttpRequest.newBuilder(URI(release.url))
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", "CavChat-updater")
                .GET().build()
            val response = try {
                http.send(request, HttpResponse.BodyHandlers.ofInputStream())
            } catch (e: IOException) {
                throw UpdateDownloadException(UpdateDownloadException.Reason.Network, "download failed: ${e.message}", e)
            }
            val body = response.body()
            // a blocking read does not see the coroutine's cancellation: closing the stream ends it
            val closeOnCancel = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it != null) runCatching { body.close() } }
            try {
                if (response.statusCode() != 200) {
                    throw UpdateDownloadException(UpdateDownloadException.Reason.Network, "download failed: HTTP ${response.statusCode()}")
                }
                val announced = response.headers().firstValueAsLong("Content-Length").orElse(-1)
                if (announced >= 0 && announced != release.size) {
                    throw UpdateDownloadException(
                        UpdateDownloadException.Reason.Verification,
                        "the server sends $announced bytes, the manifest lists ${release.size}",
                    )
                }
                val sha = copy(body, part, release.size, onProgress)
                if (part.length() != release.size) {
                    throw UpdateDownloadException(UpdateDownloadException.Reason.Verification, "${part.length()} bytes, the manifest lists ${release.size}")
                }
                if (!sha.equals(release.sha256, ignoreCase = true)) {
                    throw UpdateDownloadException(UpdateDownloadException.Reason.Verification, "sha256 $sha, the manifest lists ${release.sha256}")
                }
                Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                dest
            } catch (e: Throwable) {
                part.delete()
                currentCoroutineContext().ensureActive()
                if (e is UpdateDownloadException) throw e
                throw UpdateDownloadException(UpdateDownloadException.Reason.Network, "download failed: ${e.message}", e)
            } finally {
                closeOnCancel?.dispose()
                runCatching { body.close() }
            }
        }

    /** Copies [input] to [dest], at most [limit] bytes, and returns their sha256. */
    private suspend fun copy(input: InputStream, dest: File, limit: Long, onProgress: (Long, Long) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 16)
        var received = 0L
        var reported = 0L
        dest.outputStream().use { out ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                received += n
                if (received > limit) {
                    throw UpdateDownloadException(UpdateDownloadException.Reason.Verification, "more than the ${limit} bytes the manifest lists")
                }
                out.write(buf, 0, n)
                digest.update(buf, 0, n)
                // about every 256 KB, and at the end
                if (received - reported >= (1 shl 18) || received == limit) {
                    reported = received
                    onProgress(received, limit)
                }
            }
        }
        return UpdateVerify.hex(digest.digest())
    }
}
