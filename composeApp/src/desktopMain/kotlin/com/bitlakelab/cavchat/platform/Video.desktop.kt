package com.bitlakelab.cavchat.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Uses ffmpeg and ffprobe when they are on the PATH (the JVM has no video decoder). */
internal class DesktopVideoFrames : VideoFrames {
    private fun tool(name: String): String? =
        (System.getenv("PATH").orEmpty().split(File.pathSeparator) + listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"))
            .map { File(it, name) }.firstOrNull { it.canExecute() }?.path

    private fun run(vararg cmd: String): String? = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(false).start()
        val out = p.inputStream.bufferedReader().readText()
        p.errorStream.readBytes()
        if (p.waitFor() == 0) out else null
    }.getOrNull()

    override suspend fun audioTrack(path: String, maxMs: Long): ByteArray? = withContext(Dispatchers.IO) {
        val ffmpeg = tool("ffmpeg") ?: return@withContext null
        val out = File.createTempFile("cavchat-sound", ".wav")
        try {
            run(
                ffmpeg, "-v", "error", "-i", path, "-vn", "-t", "%.3f".format(java.util.Locale.ROOT, maxMs / 1000.0),
                "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", "-f", "wav", "-y", out.path,
            ) ?: return@withContext null
            // a video without sound gives a header and no samples
            out.readBytes().takeIf { it.size > 44 }
        } finally {
            out.delete()
        }
    }

    override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? =
        withContext(Dispatchers.IO) {
            val ffmpeg = tool("ffmpeg") ?: return@withContext null
            val ffprobe = tool("ffprobe") ?: return@withContext null
            val seconds = run(ffprobe, "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", path)
                ?.trim()?.toDoubleOrNull() ?: return@withContext null
            val duration = (seconds * 1000).toLong()
            val times = VideoFrames.times(duration, everyMs, maxFrames)
            val dir = kotlin.io.path.createTempDirectory("cavchat-frames").toFile()
            try {
                val frames = times.mapIndexedNotNull { i, t ->
                    val out = File(dir, "f$i.jpg")
                    run(
                        ffmpeg, "-v", "error", "-ss", "%.3f".format(java.util.Locale.ROOT, t / 1000.0), "-i", path, "-frames:v", "1",
                        "-vf", "scale='min($maxSide,iw)':'min($maxSide,ih)':force_original_aspect_ratio=decrease", "-q:v", "4", "-y", out.path,
                    ) ?: return@mapIndexedNotNull null
                    onFrame(i + 1, times.size)
                    out.takeIf { it.isFile }?.let { VideoFrame(t, it.readBytes()) }
                }
                VideoScan(duration, frames)
            } finally {
                dir.deleteRecursively()
            }
        }
}
