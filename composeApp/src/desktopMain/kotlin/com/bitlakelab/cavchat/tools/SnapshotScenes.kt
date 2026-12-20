package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.converter.ConversionRun
import com.bitlakelab.cavchat.tools.converter.ConvertPhase
import com.bitlakelab.cavchat.tools.converter.ConvertRequest
import com.bitlakelab.cavchat.tools.converter.ConvertResult
import com.bitlakelab.cavchat.tools.converter.ConvertUpdate
import com.bitlakelab.cavchat.tools.converter.ConverterBackend
import com.bitlakelab.cavchat.tools.converter.ConverterStage
import com.bitlakelab.cavchat.tools.converter.ModelConverter
import com.bitlakelab.cavchat.tools.converter.ModelFormat
import com.bitlakelab.cavchat.tools.converter.ModelSource
import com.bitlakelab.cavchat.tools.esp32.BundledEsp32
import com.bitlakelab.cavchat.tools.esp32.Esp32Bundle
import com.bitlakelab.cavchat.tools.esp32.Esp32Task
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.SimulatedBoard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module

/**
 * Scenes for the snapshot tool (`tools:converter@progress` …): the tools on stand-ins that stop
 * where a picture wants them, so the docs show every state without a model or a board.
 */
internal object SnapshotScenes {
    private const val MIB = 1L shl 20

    /** Puts the tools in [scene] (null: as they are) before [route] is drawn. */
    suspend fun apply(route: String, scene: String?) {
        if (!route.startsWith("tools") || scene == null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val backend = SceneConverterBackend(scene)
        val converter = ModelConverter(backend, scope, now = { System.currentTimeMillis() - if (scene == "progress") 12_000 else 0 })
        if (route == "tools:esp32") {
            esp32(scene, converter, scope)
            return
        }
        val board = Esp32Wizard(Esp32Bundle(SimulatedBoard(), "/esp32/firmware", "/esp32/models", SimulatedBoard.FIRMWARE, BundledEsp32.host()), scope)
        loadKoinModules(module { single { ToolsSupport(converter, board) } })
        when (scene) {
            "empty", "home" -> Unit
            "options", "progress", "result", "error" -> {
                converter.pick("/Users/you/Downloads/gemma-3-1b-it")
                converter.state.first { it.stage == ConverterStage.Options }
                if (scene != "options") {
                    converter.convert()
                    val want = when (scene) {
                        "progress" -> ConverterStage.Converting
                        "result" -> ConverterStage.Done
                        else -> ConverterStage.Failed
                    }
                    withTimeout(8_000) { converter.state.first { it.stage == want && (want != ConverterStage.Converting || it.fraction != null) } }
                }
            }
            else -> error("unknown scene $scene")
        }
    }

    /**
     * Tools › ESP32 on a simulated board: `noboard`, `busy` (another program has the port),
     * `blank` (no system), `flashing`, `models` (add a model), `installing`, `story` (a story being
     * written), `wifi` (the Wi-Fi sheet).
     */
    private suspend fun esp32(scene: String, converter: ModelConverter, scope: CoroutineScope) {
        val board = when (scene) {
            "noboard" -> SimulatedBoard(plugged = false)
            "busy" -> SimulatedBoard(portBusy = true)
            "blank" -> SimulatedBoard(system = null)
            "flashing" -> SimulatedBoard(system = null, pauseFlashAt = 0.62f)
            "models" -> SimulatedBoard()
            "installing" -> SimulatedBoard(pauseInstallAt = 0.4f)
            "story" -> SimulatedBoard(store = mutableSetOf("quijote-260k", "stories260K"), running = "stories260K", pauseStoryAfter = 21)
            "wifi" -> SimulatedBoard(store = mutableSetOf("quijote-260k"), running = "quijote-260k")
            else -> error("unknown scene $scene")
        }
        val wizard = Esp32Wizard(
            Esp32Bundle(board, "/esp32/firmware", "/esp32/models", SimulatedBoard.FIRMWARE, BundledEsp32.host()), scope,
        )
        loadKoinModules(module { single { ToolsSupport(converter, wizard) } })
        wizard.lookAtPorts()
        withTimeout(8_000) {
            wizard.state.first { s ->
                when (scene) {
                    "noboard" -> s.searched
                    "busy" -> s.problem != null
                    else -> s.board != null && s.task == null
                }
            }
            when (scene) {
                "flashing" -> {
                    wizard.installSystem()
                    wizard.state.first { ((it.task as? Esp32Task.Flashing)?.fraction ?: 0f) >= 0.6f }
                }
                "installing" -> {
                    wizard.select("stories260K")
                    wizard.installModel()
                    wizard.state.first { ((it.task as? Esp32Task.Installing)?.fraction ?: 0f) >= 0.4f }
                }
                "story" -> {
                    wizard.ask("Once upon a time")
                    wizard.state.first { it.story?.text?.endsWith("day, ") == true || it.story?.running == false }
                }
                "wifi" -> {
                    wizard.openWifi()
                    wizard.state.first { it.wifi?.networks != null && it.task == null }
                }
            }
        }
    }

    private class SceneConverterBackend(private val scene: String) : ConverterBackend {
        private val repo = "/Users/you/Documents/CavChat/Converted"

        override suspend fun inspect(path: String) = ModelSource(
            path, "gemma-3-1b-it", folder = true, format = ModelFormat.HuggingFace, bytes = 1_999_844_112,
            architecture = "Gemma3ForCausalLM", precision = "BF16",
        )

        override fun destination() = repo
        override fun rememberDestination(path: String) = Unit
        override fun repositoryIn(folder: String) = folder
        override fun reveal(path: String) = Unit
        override val revealLabel = "Show in Finder"
        override fun chooseModel(folder: Boolean): String? = null
        override fun chooseTokenizer(): String? = null
        override fun chooseDestination(current: String): String? = null

        override fun start(request: ConvertRequest) = object : ConversionRun {
            override val updates = flow {
                emit(ConvertUpdate.Progress(ConvertPhase.Reading, null))
                delay(if (scene == "result") 3_100 else 50)
                when (scene) {
                    "progress" -> {
                        emit(ConvertUpdate.Progress(ConvertPhase.Converting, 0.42f, 800 * MIB, 340))
                        awaitCancellation()
                    }
                    "result" -> emit(
                        ConvertUpdate.Finished(
                            ConvertResult(
                                "gemma-3-1b-it", 1, repo, request.source.bytes, 800 * MIB, "Q4_K_M",
                                "cavs-mesh run gemma-3-1b-it --source $repo", seconds = 3.4,
                            ),
                        ),
                    )
                    else -> emit(
                        ConvertUpdate.Failed(
                            "No space left on device (os error 28)",
                            "Hugging Face safetensors: 340 tensors, written in Q4_K_M: 762.5 MiB\n" +
                                "Error: writing /Users/you/Documents/CavChat/.cavs-mesh-import-x1/gemma-3-1b-it.gguf: No space left on device (os error 28)\n",
                        ),
                    )
                }
            }

            override fun cancel() = Unit
        }
    }
}
