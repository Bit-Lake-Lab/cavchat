package com.bitlakelab.cavchat.tools.converter

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the converter is: picking, looking at the pick, choosing options, converting, done. */
enum class ConverterStage { Pick, Inspecting, Options, Converting, Done, Failed }

data class ConverterState(
    val stage: ConverterStage = ConverterStage.Pick,
    val source: ModelSource? = null,
    val name: String = "",
    val type: String = Precisions.Small.type,
    val tokenizer: String? = null,
    /** The folder the user picked to save in. */
    val destination: String = "",
    /** The repository the model goes in: [destination], or a folder inside it when it holds other files. */
    val repository: String = "",
    val phase: ConvertPhase? = null,
    /** The phase's share done, when known. */
    val fraction: Float? = null,
    /** The converted model's size, once `import` said it. */
    val outputBytes: Long? = null,
    val startedAtMs: Long = 0,
    val finishedAtMs: Long = 0,
    val result: ConvertResult? = null,
    /** What went wrong, in plain words. */
    val error: String? = null,
    /** Everything `import` wrote, for "Show details". */
    val details: String? = null,
) {
    val nameError: String?
        get() = when {
            name.isBlank() -> "Give it a name"
            !ModelNames.valid(name) -> "Use letters, digits and . _ - + only"
            else -> null
        }

    val needsTokenizer: Boolean get() = source?.tokenizer == TokenizerNeed.Required && tokenizer.isNullOrBlank()

    val canConvert: Boolean
        get() = stage == ConverterStage.Options && source != null && source.problem == null && source.format != null &&
            nameError == null && !needsTokenizer && destination.isNotBlank()
}

/**
 * The model converter: one model at a time, through `cavs-mesh import`. It lives as long as the
 * app, so a conversion goes on while the user is elsewhere and is there when they come back.
 */
class ModelConverter(
    private val backend: ConverterBackend,
    private val scope: CoroutineScope,
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private val _state = MutableStateFlow(ConverterState(destination = backend.destination()))
    val state: StateFlow<ConverterState> = _state.asStateFlow()

    private var inspecting: Job? = null
    private var running: ConversionRun? = null
    private var job: Job? = null

    /** The drop target the pick area wears (desktop: files dragged from Finder or Explorer). */
    fun dropTarget(onHover: (Boolean) -> Unit) = backend.dropTarget(onHover) { pick(it) }

    /** Opens the system's chooser (call it from the UI thread) and looks at what was picked. */
    fun choose(folder: Boolean) {
        backend.chooseModel(folder)?.let(::pick)
    }

    /** Looks at [path] and moves to the options, with a name and a precision made for it. */
    fun pick(path: String) {
        if (_state.value.stage == ConverterStage.Converting) return
        inspecting?.cancel()
        _state.update { it.copy(stage = ConverterStage.Inspecting, error = null, details = null, result = null) }
        inspecting = scope.launch {
            val source = try {
                backend.inspect(path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelSource(path, path.substringAfterLast('/').substringAfterLast('\\'), false, null, 0, problem = "CavChat couldn't read it: ${e.message ?: "an error"}")
            }
            val repository = runCatching { backend.repositoryIn(_state.value.destination) }.getOrDefault(_state.value.destination)
            _state.update {
                it.copy(
                    stage = ConverterStage.Options,
                    source = source,
                    repository = repository,
                    name = ModelNames.from(source.title),
                    type = Precisions.default(source),
                    tokenizer = source.tokenizerFound,
                )
            }
        }
    }

    fun setName(name: String) = _state.update { it.copy(name = name.trim()) }

    fun setType(type: String) = _state.update { it.copy(type = type) }

    fun chooseTokenizer() {
        backend.chooseTokenizer()?.let { t -> _state.update { it.copy(tokenizer = t) } }
    }

    fun chooseDestination() {
        backend.chooseDestination(_state.value.destination)?.let { d ->
            backend.rememberDestination(d)
            _state.update { it.copy(destination = d, repository = backend.repositoryIn(d)) }
        }
    }

    /** Back to the drop area, keeping the folder. */
    fun startOver() {
        if (_state.value.stage == ConverterStage.Converting) return
        inspecting?.cancel()
        _state.value = ConverterState(destination = _state.value.destination)
    }

    /** From an error back to the options, to try again. */
    fun backToOptions() = _state.update {
        if (it.source == null) ConverterState(destination = it.destination) else it.copy(stage = ConverterStage.Options, error = null, details = null)
    }

    fun convert() {
        val s = _state.value
        if (!s.canConvert) return
        val source = s.source ?: return
        val repository = backend.repositoryIn(s.destination)
        val request = ConvertRequest(source, s.name, s.type, repository, s.tokenizer?.takeIf { source.tokenizer != TokenizerNeed.None })
        val run = try {
            backend.start(request)
        } catch (e: Exception) {
            _state.update { it.copy(stage = ConverterStage.Failed, error = "CAVS Mesh couldn't start.", details = e.message) }
            return
        }
        running = run
        _state.update {
            it.copy(
                stage = ConverterStage.Converting, phase = ConvertPhase.Reading, fraction = null, outputBytes = null,
                startedAtMs = now(), error = null, details = null, result = null,
            )
        }
        job = scope.launch {
            try {
                run.updates.collect { u ->
                    when (u) {
                        is ConvertUpdate.Progress -> _state.update {
                            it.copy(phase = u.phase, fraction = u.fraction, outputBytes = u.outputBytes ?: it.outputBytes)
                        }
                        is ConvertUpdate.Finished -> _state.update { it.copy(stage = ConverterStage.Done, result = u.result, phase = null, finishedAtMs = now()) }
                        is ConvertUpdate.Failed -> _state.update {
                            it.copy(stage = ConverterStage.Failed, error = ImportCommand.explain(u.message), details = u.details.ifBlank { u.message }, phase = null)
                        }
                        ConvertUpdate.Cancelled -> _state.update { it.copy(stage = ConverterStage.Options, phase = null, fraction = null) }
                    }
                }
                // a run whose updates ended without an outcome stopped on its own
                if (_state.value.stage == ConverterStage.Converting) {
                    _state.update { it.copy(stage = ConverterStage.Failed, error = "The conversion stopped.", phase = null) }
                }
            } finally {
                running = null
            }
        }
    }

    fun cancel() {
        running?.cancel()
    }

    fun reveal() {
        _state.value.result?.repository?.let(backend::reveal)
    }

    val revealLabel: String get() = backend.revealLabel
}
