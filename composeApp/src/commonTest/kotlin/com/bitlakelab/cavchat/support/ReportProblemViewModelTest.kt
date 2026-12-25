package com.bitlakelab.cavchat.support

import com.bitlakelab.cavchat.platform.PickedFile
import com.bitlakelab.cavchat.ui.support.ImageNotice
import com.bitlakelab.cavchat.ui.support.ReportProblemViewModel
import com.bitlakelab.cavchat.ui.support.ReportUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReportProblemViewModelTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.vm(client: FakeSupportClient, identity: FakeReporterIdentity, details: FakeDetails = FakeDetails()): ReportProblemViewModel {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return ReportProblemViewModel(client, identity, details, fakeImages(), locale = { "es-ES" }, work = dispatcher)
    }

    private val ReportProblemViewModel.editing get() = state.value as ReportUiState.Editing

    private fun ReportProblemViewModel.fill(title: String = "It crashes", description: String = "When I open the picker.") {
        setType(ReportType.Problem); setTitle(title); setDescription(description)
    }

    @Test
    fun anAnonymousReportGoesWithTheNameAndEmailTypedAndRemembersThem() = runTest {
        val client = FakeSupportClient()
        val identity = FakeReporterIdentity()
        val details = FakeDetails()
        val vm = vm(client, identity, details)
        vm.start("settings")
        assertEquals(listOf("settings"), details.screens)
        assertEquals("settings", vm.editing.details?.metadata?.get("screen"))

        vm.fill()
        vm.setName("Bit Lake Lab test"); vm.setEmail("admin@bitlakelab.com")
        vm.send()

        val sent = assertIs<ReportUiState.Sent>(vm.state.value)
        assertEquals("#1", sent.ticket.reference)
        assertEquals("admin@bitlakelab.com", sent.email)
        val s = client.submissions.single()
        assertNull(s.idToken)
        assertEquals(0, identity.tokenCalls)
        assertEquals("problem", s.ticket.category)
        assertEquals(TicketReporter("Bit Lake Lab test", "admin@bitlakelab.com", "es"), s.ticket.reporter)
        assertEquals("settings", s.ticket.context.metadata["screen"])
        assertEquals("Bit Lake Lab test" to "admin@bitlakelab.com", identity.remembered())
    }

    @Test
    fun theNextFormStartsBlankWithTheRememberedNameAndEmail() = runTest {
        val identity = FakeReporterIdentity().apply { name = "Ana"; email = "ana@example.com" }
        val vm = vm(FakeSupportClient(), identity)
        vm.start("chat")
        assertEquals("Ana", vm.editing.form.name)
        assertEquals("ana@example.com", vm.editing.form.email)
        vm.fill(); vm.send()
        assertIs<ReportUiState.Sent>(vm.state.value)
        vm.closed()
        vm.start("chat")
        val again = vm.editing.form
        assertEquals("", again.title)
        assertEquals(ReportType.Bug, again.type)
        assertEquals("Ana", again.name)
    }

    @Test
    fun signedInTheReportCarriesTheAccountsTokenAndProfile() = runTest {
        val client = FakeSupportClient()
        val identity = FakeReporterIdentity(Reporter.Account("Orelvis", "me@example.com"), token = "id-token")
        val vm = vm(client, identity)
        vm.start("chat")
        assertEquals("Orelvis", vm.editing.form.name)
        assertEquals("me@example.com", vm.editing.form.email)
        vm.fill(); vm.send()
        val s = client.submissions.single()
        assertEquals("id-token", s.idToken)
        assertEquals(TicketReporter("Orelvis", "me@example.com", "es"), s.ticket.reporter)
        // signed in, nothing is remembered on the device
        assertEquals("" to "", identity.remembered())
    }

    @Test
    fun anAccountWithoutAnEmailAsksForOneSupportNeedsIt() = runTest {
        val client = FakeSupportClient()
        val vm = vm(client, FakeReporterIdentity(Reporter.Account("Orelvis", null), token = "id-token"))
        vm.start("chat")
        vm.fill(); vm.send()
        assertEquals(setOf(FormProblem.EmailInvalid), vm.editing.problems)
        assertTrue(client.submissions.isEmpty())
        vm.setEmail("me@example.com"); vm.send()
        val s = client.submissions.single()
        assertEquals("id-token", s.idToken)
        assertEquals(TicketReporter("Orelvis", "me@example.com", "es"), s.ticket.reporter)
    }

    @Test
    fun signingInWhileTheFormIsOpenFillsInTheAccount() = runTest {
        val identity = FakeReporterIdentity()
        val vm = vm(FakeSupportClient(), identity)
        vm.start("settings")
        identity.state.value = Reporter.Account(null, "me@example.com")
        assertIs<Reporter.Account>(vm.editing.reporter)
        assertEquals("me@example.com", vm.editing.form.email)
        assertEquals("", vm.editing.form.name)
    }

    @Test
    fun sendShowsWhatToFixAndAFixedFieldLosesItsMessage() = runTest {
        val client = FakeSupportClient()
        val vm = vm(client, FakeReporterIdentity())
        vm.start("settings")
        vm.setEmail("not-an-email")
        vm.send()
        assertEquals(
            setOf(FormProblem.TitleMissing, FormProblem.DescriptionMissing, FormProblem.NameMissing, FormProblem.EmailInvalid),
            vm.editing.problems,
        )
        vm.setTitle("Title")
        assertEquals(setOf(FormProblem.DescriptionMissing, FormProblem.NameMissing, FormProblem.EmailInvalid), vm.editing.problems)
        assertTrue(client.submissions.isEmpty())
    }

    @Test
    fun aFailureKeepsTheFormAndTryingAgainSendsIt() = runTest {
        val client = FakeSupportClient(SupportResult.Failed(SupportError.Network))
        val vm = vm(client, FakeReporterIdentity().apply { name = "Ana"; email = "ana@example.com" })
        vm.start("chat")
        vm.fill(); vm.send()
        val failed = assertIs<ReportUiState.Failed>(vm.state.value)
        assertEquals(SupportError.Network, failed.error)
        assertEquals("It crashes", failed.form.title)
        vm.send()
        assertIs<ReportUiState.Sent>(vm.state.value)
        assertEquals(2, client.submissions.size)
    }

    @Test
    fun whileSendingTheFormIsLocked() = runTest {
        val client = FakeSupportClient().apply { gate = CompletableDeferred() }
        val vm = vm(client, FakeReporterIdentity().apply { name = "Ana"; email = "ana@example.com" })
        vm.start("chat")
        vm.fill(); vm.send()
        assertIs<ReportUiState.Sending>(vm.state.value)
        vm.setTitle("changed"); vm.send()
        assertEquals(1, client.submissions.size)
        client.gate!!.complete(Unit)
        assertIs<ReportUiState.Sent>(vm.state.value)
        assertEquals("It crashes", client.submissions.single().ticket.subject)
    }

    @Test
    fun imagesAreAddedUpToFiveAndRemoved() = runTest {
        val client = FakeSupportClient()
        val vm = vm(client, FakeReporterIdentity().apply { name = "Ana"; email = "ana@example.com" })
        vm.start("chat")
        repeat(5) { vm.addImage(PickedFile("shot$it.png", "image/png", ByteArray(400_000))) }
        assertEquals(5, vm.editing.form.images.size)
        assertEquals(0, vm.preparingImages.value)
        vm.addImage(PickedFile("six.png", "image/png", ByteArray(400_000)))
        assertEquals(ImageNotice.TooMany, vm.editing.notice)
        assertEquals(5, vm.editing.form.images.size)
        vm.dismissNotice()
        assertNull(vm.editing.notice)
        vm.removeImage(0)
        assertEquals(listOf("shot1.jpg", "shot2.jpg", "shot3.jpg", "shot4.jpg"), vm.editing.form.images.map { it.name })
        vm.fill(); vm.send()
        assertEquals(4, client.submissions.single().images.size)
    }

    @Test
    fun anImageThatCannotBeReadSaysSo() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = ReportProblemViewModel(FakeSupportClient(), FakeReporterIdentity(), FakeDetails(), ReportImages { _, _, _ -> null }, { "en" }, dispatcher)
        vm.start("chat")
        vm.addImage(PickedFile("broken.jpg", "image/jpeg", ByteArray(500_000)))
        assertEquals(ImageNotice.Unreadable, vm.editing.notice)
        assertTrue(vm.editing.form.images.isEmpty())
    }

    @Test
    fun closingKeepsADraftForNextTime() = runTest {
        val vm = vm(FakeSupportClient(), FakeReporterIdentity())
        vm.start("chat")
        vm.setTitle("Half written")
        vm.closed()
        vm.start("settings")
        assertEquals("Half written", vm.editing.form.title)
        assertEquals("settings", vm.editing.details?.metadata?.get("screen"))
    }

    @Test
    fun reportingAnAnswerStartsWithItQuotedAndSendsOnlyWhatIsLeftInTheForm() = runTest {
        val client = FakeSupportClient()
        val identity = FakeReporterIdentity().apply { name = "Ana"; email = "ana@example.com" }
        val vm = vm(client, identity)
        vm.start("chat")
        vm.setTitle("A half-written problem")
        vm.closed()

        val prefill = AnswerReport.prefill("The offensive answer.", "Report of an AI answer", "Why?", "The answer:")
        vm.start(AnswerReport.SCREEN, prefill)
        val form = vm.editing.form
        assertEquals(ReportType.Problem, form.type)
        assertEquals("Report of an AI answer", form.title)
        assertEquals("Why?\n\n\nThe answer:\nThe offensive answer.", form.description)
        assertEquals("Ana", form.name)
        assertEquals(AnswerReport.SCREEN, vm.editing.details?.metadata?.get("screen"))

        // the person decides what goes: here they drop the answer and write their own words
        vm.setDescription("It insulted me.")
        vm.send()
        assertIs<ReportUiState.Sent>(vm.state.value)
        val ticket = client.submissions.single().ticket
        assertEquals("It insulted me.", ticket.description)
        assertEquals("problem", ticket.category)
        assertEquals(AnswerReport.SCREEN, ticket.context.metadata["screen"])
        assertTrue(ticket.context.metadata.values.none { "offensive" in it })
    }

    @Test
    fun anAnswerTooLongForSupportIsCut() {
        val p = AnswerReport.prefill("x".repeat(20_000), "t".repeat(500), "Why?", "The answer:")
        assertEquals(SupportLimits.DESCRIPTION_MAX, p.description.length)
        assertTrue(p.description.endsWith("…"))
        assertEquals(SupportLimits.TITLE_MAX, p.title.length)
        assertEquals("Why?\n\n\nThe answer:\nshort", AnswerReport.prefill("  short \n", "t", "Why?", "The answer:").description)
    }
}
