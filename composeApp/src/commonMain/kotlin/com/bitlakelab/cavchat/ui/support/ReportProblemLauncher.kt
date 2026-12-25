package com.bitlakelab.cavchat.ui.support

import com.bitlakelab.cavchat.support.ReportPrefill
import com.bitlakelab.cavchat.support.SupportConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Report a problem" asked for from [screen] (`settings`, `chat`, `cavcode`…), sent with the
 * report; [prefill], what the form starts with ("Report this answer").
 */
data class ReportRequest(val screen: String, val prefill: ReportPrefill? = null)

/**
 * Opens "Report a problem" from any screen or menu; [ReportProblemHost], once at the app's root,
 * shows it. Without a support key in the build the feature is off: [available] is false and the
 * entries that would open it are not shown.
 */
class ReportProblemLauncher(config: SupportConfig) {
    val available: Boolean = config.enabled

    private val _request = MutableStateFlow<ReportRequest?>(null)
    val request: StateFlow<ReportRequest?> = _request.asStateFlow()

    fun open(screen: String, prefill: ReportPrefill? = null) {
        if (available) _request.value = ReportRequest(screen, prefill)
    }

    fun close() {
        _request.value = null
    }
}
