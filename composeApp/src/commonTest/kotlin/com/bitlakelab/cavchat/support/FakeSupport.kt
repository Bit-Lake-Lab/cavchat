package com.bitlakelab.cavchat.support

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A [SupportClient] that answers with what the test queued, keeping every report it was given. */
class FakeSupportClient(vararg answers: SupportResult) : SupportClient {
    class Submission(val ticket: NewTicket, val images: List<ReportImage>, val idToken: String?)

    val submissions = mutableListOf<Submission>()
    private val queue = ArrayDeque(answers.toList())
    /** When set, a submission waits for it (to see the Sending state). */
    var gate: CompletableDeferred<Unit>? = null
    var nextNumber = 1

    override suspend fun submit(ticket: NewTicket, images: List<ReportImage>, idToken: IdTokenSource?): SupportResult {
        submissions += Submission(ticket, images, idToken?.token(refresh = false))
        gate?.await()
        return queue.removeFirstOrNull() ?: nextNumber++.let { SupportResult.Sent(SubmittedTicket(it, "#$it", "https://support.example.com/t/$it?k=key")) }
    }
}

class FakeReporterIdentity(reporter: Reporter = Reporter.Anonymous, var token: String? = null) : ReporterIdentity {
    val state = MutableStateFlow(reporter)
    override val reporter: StateFlow<Reporter> = state
    var name = ""
    var email = ""
    var tokenCalls = 0

    override suspend fun idToken(refresh: Boolean): String? { tokenCalls++; return token }
    override fun remembered(): Pair<String, String> = name to email
    override fun remember(name: String, email: String) { this.name = name; this.email = email }
}

val TEST_DETAILS = ReportDetails("0.1.0", "CavChat/0.1.0 (macos 26.2; Mac16,7)", mapOf("platform" to "macos", "screen" to "settings"))

/** Details that say where they were asked from. */
class FakeDetails : ReportDetailsSource {
    val screens = mutableListOf<String>()
    override suspend fun collect(screen: String): ReportDetails {
        screens += screen
        return TEST_DETAILS.copy(metadata = TEST_DETAILS.metadata + ("screen" to screen))
    }
}

/** Images that need no codec: every encode gives a small JPEG. */
fun fakeImages(): ReportImages = ReportImages { _, _, _ -> byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3) }
