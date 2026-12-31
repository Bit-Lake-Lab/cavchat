package com.bitlakelab.cavchat.models

import com.bitlakelab.cavchat.engine.LinkAsk
import com.bitlakelab.cavchat.engine.LinkErrors
import com.bitlakelab.cavchat.engine.LinkReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Adding a model from a link the user pastes: the link is checked first ([resolve], which
 * downloads nothing), a link with several models asks which one, one that cannot be used says
 * why, and only then the user installs it.
 */
class LinkAdder(private val scope: CoroutineScope, private val resolve: suspend (LinkAsk) -> LinkReport) {
    sealed interface State {
        data object Asking : State
        data class Checking(val ask: LinkAsk) : State
        /** The link holds several models. */
        data class Choosing(val ask: LinkAsk, val report: LinkReport) : State
        /** It runs here: what installing it means. */
        data class Ready(val ask: LinkAsk, val report: LinkReport) : State
        /** It cannot be added: [why], and the links its page has to models, which may be tried. */
        data class Refused(val why: String, val suggestions: List<String> = emptyList()) : State
    }

    private val _state = MutableStateFlow<State>(State.Asking)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    /** Checks the link in a pasted [text]. */
    fun check(text: String) {
        if (text.isNotBlank()) check(LinkAsk.of(text))
    }

    /** Picks one of the models a link holds. */
    fun choose(file: String) {
        val ask = when (val s = _state.value) {
            is State.Choosing -> s.ask
            is State.Ready -> s.ask
            else -> return
        }
        check(ask.copy(file = file))
    }

    /** From a model that can be installed, back to the other ones its link holds. */
    fun others() {
        val s = _state.value as? State.Ready ?: return
        if (s.report.variants.size > 1) _state.value = State.Choosing(s.ask, s.report)
    }

    /** Back to the link: stops the check under way. */
    fun edit() {
        job?.cancel()
        _state.value = State.Asking
    }

    private fun check(ask: LinkAsk) {
        job?.cancel()
        _state.value = State.Checking(ask)
        job = scope.launch {
            val next = try {
                val report = resolve(ask)
                val refusal = report.refusal()
                when {
                    report.mustChoose -> State.Choosing(ask, report)
                    refusal != null -> State.Refused(refusal, report.suggestions)
                    else -> State.Ready(ask, report)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                State.Refused(LinkErrors.describe(t))
            }
            _state.value = next
        }
    }
}
