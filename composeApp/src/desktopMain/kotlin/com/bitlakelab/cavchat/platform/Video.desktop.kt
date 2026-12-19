package com.bitlakelab.cavchat.platform

import com.bitlakelab.cavchat.media.Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Reads videos with what the computer has (the JVM has no video decoder):
 * - macOS: its own AVFoundation (`osascript`, resources/cavchat/video/frames.js) for the stills and
 *   `afconvert` for the sound, both part of macOS; ffmpeg only when those fail.
 * - Windows: ffmpeg when installed; else Windows' own decoder (WinRT's MediaComposition through
 *   PowerShell, frames.ps1) for the stills, without the sound.
 * - Linux: ffmpeg when installed.
 */
internal class DesktopVideoFrames(
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val tool: (String) -> String? = ::findTool,
) : VideoFrames {
    private val mac get() = osName.startsWith("Mac")
    private val windows get() = osName.startsWith("Windows")

    override val readsSound: Boolean get() = mac || tool("ffmpeg") != null

    override suspend fun scan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? =
        withContext(Dispatchers.IO) {
            if (mac) {
                platformScan("frames.js", onFrame) { script, dir ->
                    listOf("/usr/bin/osascript", "-l", "JavaScript", script.path, path, dir.path, "$maxSide", "$everyMs", "$maxFrames")
                }?.let { return@withContext it }
            }
            ffmpegScan(path, everyMs, maxFrames, maxSide, onFrame)?.let { return@withContext it }
            if (!windows) return@withContext null
            platformScan("frames.ps1", onFrame) { script, dir ->
                listOf(
                    "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.path,
                    "-Video", path, "-OutDir", dir.path, "-MaxSide", "$maxSide", "-EveryMs", "$everyMs", "-MaxFrames", "$maxFrames",
                )
            }
        }

    override suspend fun audioTrack(path: String, maxMs: Long): ByteArray? = withContext(Dispatchers.IO) {
        val out = File.createTempFile("cavchat-sound", ".wav")
        try {
            fun read() = out.takeIf { it.length() > 0 }?.readBytes()?.let { Wav.plainPcm16(it, maxMs) }
            if (mac && run("/usr/bin/afconvert", "-f", "WAVE", "-d", "LEI16@16000", "-c", "1", path, out.path) != null) {
                read()?.let { return@withContext it }
            }
            val ffmpeg = tool("ffmpeg") ?: return@withContext null
            run(
                ffmpeg, "-v", "error", "-i", path, "-vn", "-t", "%.3f".format(Locale.ROOT, maxMs / 1000.0),
                "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", "-f", "wav", "-y", out.path,
            ) ?: return@withContext null
            // a video without sound gives no samples
            read()
        } finally {
            out.delete()
        }
    }

    private fun ffmpegScan(path: String, everyMs: Long, maxFrames: Int, maxSide: Int, onFrame: (Int, Int) -> Unit): VideoScan? {
        val ffmpeg = tool("ffmpeg") ?: return null
        val ffprobe = tool("ffprobe") ?: return null
        val seconds = run(ffprobe, "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", path)
            ?.trim()?.toDoubleOrNull() ?: return null
        val duration = (seconds * 1000).toLong()
        val times = VideoFrames.times(duration, everyMs, maxFrames)
        val dir = kotlin.io.path.createTempDirectory("cavchat-frames").toFile()
        try {
            val frames = times.mapIndexedNotNull { i, t ->
                val out = File(dir, "f$i.jpg")
                run(
                    ffmpeg, "-v", "error", "-ss", "%.3f".format(Locale.ROOT, t / 1000.0), "-i", path, "-frames:v", "1",
                    "-vf", "scale='min($maxSide,iw)':'min($maxSide,ih)':force_original_aspect_ratio=decrease", "-q:v", "4", "-y", out.path,
                ) ?: return@mapIndexedNotNull null
                onFrame(i + 1, times.size)
                out.takeIf { it.isFile }?.let { VideoFrame(t, it.readBytes()) }
            }
            return VideoScan(duration, frames).takeIf { frames.isNotEmpty() }
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * Runs the platform script [name] (from the app's resources), which writes stills into a
     * temporary folder and prints `{"duration_ms", "frames": [{"at_ms", "file"}]}`.
     */
    private fun platformScan(name: String, onFrame: (Int, Int) -> Unit, command: (File, File) -> List<String>): VideoScan? {
        val dir = kotlin.io.path.createTempDirectory("cavchat-frames").toFile()
        return try {
            val source = DesktopVideoFrames::class.java.getResourceAsStream("/cavchat/video/$name")?.use { it.readBytes() } ?: return null
            val script = File(dir, name).apply { writeBytes(source) }
            val out = run(*command(script, dir).toTypedArray(), timeoutS = 120) ?: return null
            val o = Json.parseToJsonElement(out.lines().last { it.isNotBlank() }) as? JsonObject ?: return null
            val listed = (o["frames"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val frames = listed.mapIndexedNotNull { i, f ->
                val file = (f["file"] as? JsonPrimitive)?.content?.let(::File)
                    ?.takeIf { it.isFile && it.canonicalPath.startsWith(dir.canonicalPath) } ?: return@mapIndexedNotNull null
                onFrame(i + 1, listed.size)
                VideoFrame((f["at_ms"] as? JsonPrimitive)?.longOrNull ?: 0, file.readBytes())
            }
            VideoScan((o["duration_ms"] as? JsonPrimitive)?.longOrNull ?: 0, frames).takeIf { frames.isNotEmpty() }
        } catch (_: Exception) {
            null
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun run(vararg cmd: String, timeoutS: Long = 300): String? = runCatching {
        val p = ProcessBuilder(*cmd).redirectInput(ProcessBuilder.Redirect.from(File(if (windows) "NUL" else "/dev/null"))).start()
        // both pipes drained aside, so a chatty tool never blocks and a stuck one times out
        var out = ""
        val reader = Thread { out = runCatching { p.inputStream.bufferedReader().readText() }.getOrDefault("") }.apply { isDaemon = true; start() }
        val err = Thread { runCatching { p.errorStream.readBytes() } }.apply { isDaemon = true; start() }
        if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return@runCatching null
        }
        reader.join(5_000)
        err.join(1_000)
        if (p.exitValue() == 0) out else null
    }.getOrNull()

    companion object {
        fun findTool(name: String): String? {
            val exe = if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "$name.exe" else name
            return (System.getenv("PATH").orEmpty().split(File.pathSeparator) + listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"))
                .filter { it.isNotBlank() }.map { File(it, exe) }.firstOrNull { it.canExecute() }?.path
        }
    }
}
