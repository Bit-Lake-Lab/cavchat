package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * The system's voice from the command line: `say` on macOS, PowerShell's System.Speech on
 * Windows, `spd-say` or `espeak` on Linux when installed.
 */
class DesktopTts : SystemTts {
    private val os = System.getProperty("os.name").orEmpty()
    private val linuxTool = listOf("spd-say", "espeak-ng", "espeak").firstOrNull { tool ->
        System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, tool).canExecute() }
    }
    override val available = os.startsWith("Mac") || os.startsWith("Windows") || linuxTool != null
    override val speaking = MutableStateFlow(false)
    @Volatile private var process: Process? = null

    override fun speak(text: String, language: String, rate: Float) {
        stop()
        val cmd = when {
            os.startsWith("Mac") -> listOf("say", "-r", (175 * rate).toInt().toString(), text)
            os.startsWith("Windows") -> listOf(
                "powershell", "-NoProfile", "-Command",
                "Add-Type -AssemblyName System.Speech; \$s = New-Object System.Speech.Synthesis.SpeechSynthesizer; " +
                    "\$s.Rate = ${((rate - 1f) * 5).toInt().coerceIn(-10, 10)}; \$s.Speak([Console]::In.ReadToEnd())",
            )
            linuxTool == "spd-say" -> listOf("spd-say", "-w", "-l", language.substringBefore('-'), text)
            linuxTool != null -> listOf(linuxTool, "-v", language.substringBefore('-'), text)
            else -> return
        }
        val p = runCatching { ProcessBuilder(cmd).redirectErrorStream(true).start() }.getOrNull() ?: return
        if (os.startsWith("Windows")) p.outputStream.use { it.write(text.toByteArray()) } else p.outputStream.close()
        process = p
        speaking.value = true
        Thread {
            runCatching { p.inputStream.readAllBytes(); p.waitFor() }
            if (process === p) speaking.value = false
        }.apply { isDaemon = true }.start()
    }

    override fun stop() {
        process?.destroy()
        process = null
        speaking.value = false
    }
}

@Composable
actual fun rememberSystemDictation(language: String, onText: (String) -> Unit, onError: (String) -> Unit): SystemDictation? = null
