package com.bitlakelab.cavchat.support

import com.bitlakelab.cavchat.account.AccountManager
import com.bitlakelab.cavchat.account.AccountState
import com.bitlakelab.cavchat.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Who is reporting. */
sealed interface Reporter {
    /** Not signed in: the name and email typed in the form. */
    data object Anonymous : Reporter

    /** Signed in to the CavChat account: Support verifies it with the account's ID token. */
    data class Account(val name: String?, val email: String?) : Reporter
}

/** The reporter now, the signed-in user's token, and the name and email remembered on this device. */
interface ReporterIdentity {
    val reporter: StateFlow<Reporter>

    /** The Firebase ID token while signed in, a new one with [refresh]; null signed out, or when none can be had now. */
    suspend fun idToken(refresh: Boolean = false): String?

    /** The name and email typed last time on this device, for an anonymous report. */
    fun remembered(): Pair<String, String>

    fun remember(name: String, email: String)
}

/** [ReporterIdentity] from the optional account and the app's settings. */
class AccountReporterIdentity(
    private val account: AccountManager,
    private val settings: SettingsRepository,
    scope: CoroutineScope,
) : ReporterIdentity {
    override val reporter: StateFlow<Reporter> = account.state
        .map(::toReporter)
        .stateIn(scope, SharingStarted.Eagerly, toReporter(account.state.value))

    override suspend fun idToken(refresh: Boolean): String? = account.idToken(refresh)

    override fun remembered(): Pair<String, String> =
        settings.settings.value.let { it.reportName to it.reportEmail }

    override fun remember(name: String, email: String) {
        settings.update { if (it.reportName == name && it.reportEmail == email) it else it.copy(reportName = name, reportEmail = email) }
    }

    private fun toReporter(s: AccountState): Reporter = when (s) {
        is AccountState.SignedIn -> Reporter.Account(s.profile.name?.trim()?.ifBlank { null }, s.profile.email?.trim()?.ifBlank { null })
        else -> Reporter.Anonymous
    }
}
