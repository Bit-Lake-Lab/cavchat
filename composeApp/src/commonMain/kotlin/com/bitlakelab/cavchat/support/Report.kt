package com.bitlakelab.cavchat.support

/** What Support takes in one ticket (its widget schema), and what the app keeps under it. */
internal object SupportLimits {
    const val TITLE_MAX = 160
    const val DESCRIPTION_MAX = 8000
    const val NAME_MAX = 120
    const val EMAIL_MAX = 254
    const val APP_VERSION_MAX = 60
    const val USER_AGENT_MAX = 400
    const val METADATA_KEY_MAX = 40
    const val METADATA_MAX_KEYS = 20
    const val METADATA_VALUE_MAX = 300

    const val MAX_IMAGES = 5
    /** Support refuses a larger image. */
    const val IMAGE_MAX_BYTES = 2 * 1024 * 1024
    /** Images are shrunk to this many pixels on their longest side, as the web widget does. */
    const val IMAGE_MAX_SIDE = 1600
    /**
     * Support runs where a request is cut at about 4.5 MB: five images of at most this size, with
     * the ticket itself, stay under it.
     */
    const val IMAGE_TARGET_BYTES = 750_000
    const val IMAGES_MAX_TOTAL_BYTES = 4_000_000
}

/** The ticket's type, as Support names it (the product offers these five). */
enum class ReportType(val wire: String) {
    Bug("bug"),
    Problem("problem"),
    Idea("feature"),
    Question("question"),
    Feedback("feedback"),
}

/** An image the person attached, ready to send (JPEG or PNG, within [SupportLimits]). */
class ReportImage(val name: String, val mime: String, val bytes: ByteArray) {
    override fun equals(other: Any?): Boolean =
        other is ReportImage && name == other.name && mime == other.mime && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * (31 * name.hashCode() + mime.hashCode()) + bytes.contentHashCode()
}

/** What the person writes in the form. */
data class ReportForm(
    val type: ReportType = ReportType.Bug,
    val title: String = "",
    val description: String = "",
    val images: List<ReportImage> = emptyList(),
    val name: String = "",
    val email: String = "",
)

/**
 * What the report says about where it came from, shown to the person before it is sent: the
 * app's version, a user agent, and string pairs Support lists with the ticket. Never the chats,
 * prompts or files: only what is attached by hand goes with it.
 */
data class ReportDetails(
    val appVersion: String,
    val userAgent: String,
    val metadata: Map<String, String>,
)

/** A ticket Support opened: its number ("#12") and the reporter's private page of it. */
data class SubmittedTicket(val number: Int, val reference: String, val link: String?)
