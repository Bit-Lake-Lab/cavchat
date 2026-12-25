package com.bitlakelab.cavchat.ui.support

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavchat.platform.PickedFile
import com.bitlakelab.cavchat.support.FormProblem
import com.bitlakelab.cavchat.support.IdTokenSource
import com.bitlakelab.cavchat.support.ReportDetails
import com.bitlakelab.cavchat.support.ReportDetailsSource
import com.bitlakelab.cavchat.support.ReportForm
import com.bitlakelab.cavchat.support.ReportImages
import com.bitlakelab.cavchat.support.ReportPrefill
import com.bitlakelab.cavchat.support.ReportType
import com.bitlakelab.cavchat.support.ReportValidation
import com.bitlakelab.cavchat.support.Reporter
import com.bitlakelab.cavchat.support.ReporterIdentity
import com.bitlakelab.cavchat.support.SubmittedTicket
import com.bitlakelab.cavchat.support.SupportClient
import com.bitlakelab.cavchat.support.SupportError
import com.bitlakelab.cavchat.support.SupportLimits
import com.bitlakelab.cavchat.support.SupportResult
import com.bitlakelab.cavchat.support.TicketPayload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The form's state: being written, on its way, refused, or sent. */
sealed interface ReportUiState {
    /** The states that show the form. */
    sealed interface WithForm : ReportUiState {
        val form: ReportForm
        val reporter: Reporter
        /** What goes with the report; null while it is gathered. */
        val details: ReportDetails?
    }

    data class Editing(
        override val form: ReportForm,
        override val reporter: Reporter,
        override val details: ReportDetails?,
        /** The fields to fix, shown once Send was pressed. */
        val problems: Set<FormProblem> = emptySet(),
        val notice: ImageNotice? = null,
    ) : WithForm

    data class Sending(override val form: ReportForm, override val reporter: Reporter, override val details: ReportDetails?) : WithForm

    data class Failed(
        override val form: ReportForm,
        override val reporter: Reporter,
        override val details: ReportDetails?,
        val error: SupportError,
    ) : WithForm

    /** Support opened [ticket]; its answers go to [email]. */
    data class Sent(val ticket: SubmittedTicket, val email: String) : ReportUiState
}

/** Why an image was not added. */
enum class ImageNotice { TooMany, Unreadable, TooLarge }

/**
 * "Report a problem": the form, the details that go with it, and sending it to Support.
 *
 * Lives as long as the app's root, so a report half written survives closing the form (and, on
 * Android, a rotation) and is there the next time it opens; it starts over only once sent. The
 * name and email of an anonymous report are remembered on the device for the next one; signed
 * in, they are the account's, and the report carries the account's ID token for Support to
 * verify.
 */
class ReportProblemViewModel(
    private val client: SupportClient,
    private val identity: ReporterIdentity,
    private val detailsSource: ReportDetailsSource,
    private val images: ReportImages,
    private val locale: () -> String,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _state = MutableStateFlow<ReportUiState>(fresh(null))
    val state: StateFlow<ReportUiState> = _state.asStateFlow()

    private val _preparing = MutableStateFlow(0)
    /** Images being shrunk now: Send waits for them. */
    val preparingImages: StateFlow<Int> = _preparing.asStateFlow()

    private var screen = "unknown"
    private var detailsJob: Job? = null

    init {
        viewModelScope.launch {
            identity.reporter.collect { r -> _state.update { s -> if (s is ReportUiState.Editing) s.copy(reporter = r, form = withIdentity(s.form, r)) else s } }
        }
    }

    /**
     * The form opens, from [from]: a new form after a sent one, the details gathered again. With
     * [prefill] ("Report this answer") it starts over with what that gives, which the person can
     * still change; a report being sent is left alone.
     */
    fun start(from: String, prefill: ReportPrefill? = null) {
        screen = from
        _state.update { s ->
            when {
                s is ReportUiState.Sending -> s
                prefill != null -> fresh(null).let { e ->
                    e.copy(form = e.form.copy(type = prefill.type, title = prefill.title, description = prefill.description))
                }
                else -> s
            }
        }
        _state.update { s ->
            when (s) {
                is ReportUiState.Sent -> fresh(null)
                is ReportUiState.Failed -> ReportUiState.Editing(s.form, identity.reporter.value, s.details)
                is ReportUiState.Editing -> s.copy(form = withIdentity(s.form, identity.reporter.value), reporter = identity.reporter.value)
                is ReportUiState.Sending -> s
            }
        }
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch {
            val details = gather() ?: return@launch
            setDetails(details)
        }
    }

    /** The form was closed: what is typed stays for next time. */
    fun closed() {
        _state.update { s -> if (s is ReportUiState.Failed) ReportUiState.Editing(s.form, s.reporter, s.details) else s }
    }

    fun setType(type: ReportType) = edit { it.copy(type = type) }
    fun setTitle(text: String) = edit { it.copy(title = text.replace('\n', ' ').take(SupportLimits.TITLE_MAX)) }
    fun setDescription(text: String) = edit { it.copy(description = text.take(SupportLimits.DESCRIPTION_MAX)) }
    fun setName(text: String) = edit { it.copy(name = text.replace('\n', ' ').take(SupportLimits.NAME_MAX)) }
    fun setEmail(text: String) = edit { it.copy(email = text.trim().take(SupportLimits.EMAIL_MAX)) }

    /** Adds a picked image once it is small enough to send (in the background). */
    fun addImage(file: PickedFile) {
        val s = _state.value as? ReportUiState.WithForm ?: return
        if (s is ReportUiState.Sending) return
        if (s.form.images.size + _preparing.value >= SupportLimits.MAX_IMAGES) {
            notice(ImageNotice.TooMany)
            return
        }
        _preparing.update { it + 1 }
        viewModelScope.launch {
            val result = try {
                withContext(work) { images.prepare(file) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ReportImages.Result.Unreadable
            } finally {
                _preparing.update { it - 1 }
            }
            when (result) {
                is ReportImages.Result.Ready -> edit { f -> if (f.images.size < SupportLimits.MAX_IMAGES) f.copy(images = f.images + result.image) else f }
                ReportImages.Result.Unreadable -> notice(ImageNotice.Unreadable)
                ReportImages.Result.TooLarge -> notice(ImageNotice.TooLarge)
            }
        }
    }

    fun removeImage(index: Int) = edit { f -> if (index in f.images.indices) f.copy(images = f.images.filterIndexed { i, _ -> i != index }) else f }

    fun dismissNotice() = _state.update { s -> if (s is ReportUiState.Editing) s.copy(notice = null) else s }

    /** Checks the form and sends it; again after a failure (retry). */
    fun send() {
        val s = _state.value as? ReportUiState.WithForm ?: return
        if (s is ReportUiState.Sending || _preparing.value > 0) return
        val problems = ReportValidation.problems(s.form)
        if (problems.isNotEmpty()) {
            _state.value = ReportUiState.Editing(s.form, s.reporter, s.details, problems)
            return
        }
        val form = s.form.copy(title = s.form.title.trim(), description = s.form.description.trim(), name = s.form.name.trim(), email = s.form.email.trim())
        _state.value = ReportUiState.Sending(form, s.reporter, s.details)
        if (s.reporter is Reporter.Anonymous) identity.remember(form.name, form.email)
        viewModelScope.launch {
            val details = s.details ?: gather() ?: fallbackDetails()
            val token = if (s.reporter is Reporter.Account) IdTokenSource { refresh -> identity.idToken(refresh) } else null
            val result = client.submit(TicketPayload.build(form, details, locale()), form.images, token)
            _state.value = when (result) {
                is SupportResult.Sent -> ReportUiState.Sent(result.ticket, form.email)
                is SupportResult.Failed -> ReportUiState.Failed(form, s.reporter, details, result.error)
            }
        }
    }

    private fun edit(change: (ReportForm) -> ReportForm) = _state.update { s ->
        when (s) {
            is ReportUiState.Editing -> {
                val form = change(s.form)
                // a field fixed loses its message; the others keep theirs until Send again
                s.copy(form = form, problems = if (s.problems.isEmpty()) s.problems else s.problems intersect ReportValidation.problems(form))
            }
            is ReportUiState.Failed -> ReportUiState.Editing(change(s.form), s.reporter, s.details)
            else -> s
        }
    }

    private fun notice(n: ImageNotice) = _state.update { s ->
        when (s) {
            is ReportUiState.Editing -> s.copy(notice = n)
            is ReportUiState.Failed -> ReportUiState.Editing(s.form, s.reporter, s.details, notice = n)
            else -> s
        }
    }

    private fun setDetails(details: ReportDetails) = _state.update { s ->
        when (s) {
            is ReportUiState.Editing -> s.copy(details = details)
            is ReportUiState.Sending -> s.copy(details = details)
            is ReportUiState.Failed -> s.copy(details = details)
            is ReportUiState.Sent -> s
        }
    }

    private suspend fun gather(): ReportDetails? = try {
        detailsSource.collect(screen)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Should gathering fail, the report still goes, with what is certain. */
    private fun fallbackDetails() = ReportDetails(
        appVersion = com.bitlakelab.cavchat.AppInfo.VERSION,
        userAgent = "${com.bitlakelab.cavchat.AppInfo.NAME}/${com.bitlakelab.cavchat.AppInfo.VERSION}",
        metadata = mapOf("app_version" to com.bitlakelab.cavchat.AppInfo.VERSION, "screen" to screen),
    )

    /** A blank form, its name and email filled in: the account's, or the ones remembered here. */
    private fun fresh(details: ReportDetails?): ReportUiState.Editing {
        val reporter = identity.reporter.value
        val (name, email) = identity.remembered()
        return ReportUiState.Editing(withIdentity(ReportForm(name = name, email = email), reporter), reporter, details)
    }

    /** Signed in, the account's name and email (what it has of them) replace what was typed. */
    private fun withIdentity(form: ReportForm, reporter: Reporter): ReportForm = when (reporter) {
        is Reporter.Account -> form.copy(name = reporter.name ?: form.name, email = reporter.email ?: form.email)
        Reporter.Anonymous -> form
    }
}
