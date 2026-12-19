package com.bitlakelab.cavchat.support

/** Why a report did not reach Support. Every case leaves the form as it was, ready to try again. */
sealed interface SupportError {
    /** No answer: offline, a timeout, a dropped connection. */
    data object Network : SupportError

    /** Too many reports from here for now; [retryAfterSeconds] when Support says. */
    data class RateLimited(val retryAfterSeconds: Long?) : SupportError

    /** Support does not take reports from this app now (switched off, or apps refused). */
    data object Unavailable : SupportError

    /** Support refused the app's key. */
    data object Unauthorized : SupportError

    /** Support refused the sign-in's token, a new one included (`firebase.token_invalid`). */
    data object TokenRejected : SupportError

    /** The product takes reports from signed-in people only. */
    data object SignInRequired : SupportError

    /** Support refused the email address. */
    data object InvalidEmail : SupportError

    /** Support refused the images (type or size). */
    data object ImagesRejected : SupportError

    /** Support refused other fields of the ticket. */
    data class Rejected(val fields: Set<String>) : SupportError

    /** Support failed on its side. */
    data class Server(val status: Int) : SupportError
}

sealed interface SupportResult {
    data class Sent(val ticket: SubmittedTicket) : SupportResult
    data class Failed(val error: SupportError) : SupportResult
}

/**
 * The signed-in user's Firebase ID token; `refresh` asks for a new one, after Support refused the
 * last. Null when there is none to be had.
 */
fun interface IdTokenSource {
    suspend fun token(refresh: Boolean): String?
}

/**
 * Opens tickets in Bit Lake Lab Support. With [idToken] (signed in) Support takes the reporter
 * from the token, and the ticket's `reporter` fills what the account lacks (often the email).
 */
interface SupportClient {
    suspend fun submit(ticket: NewTicket, images: List<ReportImage>, idToken: IdTokenSource?): SupportResult
}
