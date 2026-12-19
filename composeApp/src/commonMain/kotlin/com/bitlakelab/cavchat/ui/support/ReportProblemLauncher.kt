package com.bitlakelab.cavchat.ui.support

import com.bitlakelab.cavchat.support.SupportConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** "Report a problem" asked for from [screen] (`settings`, `chat`, `cavcode`…), sent with the report. */
data class ReportRequest(val screen: String)

/**
 * Opens "Report a problem" from any screen or menu; [ReportProblemHost], once at the app's root,
 * shows it. Without a support key in the build the feature is off: [available] is false and the
 * entries that would open it are not shown.
 */
class ReportProblemLauncher(config: SupportConfig) {
    val available: Boolean = config.enabled

    private val _request = MutableStateFlow<ReportRequest?>(null)
    val request: StateFlow<ReportRequest?> = _request.asStateFlow()

    fun open(screen: String) {
        if (available) _request.value = ReportRequest(screen)
    }

    fun close() {
        _request.value = null
    }
}
