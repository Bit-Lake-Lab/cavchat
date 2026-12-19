package com.bitlakelab.cavchat.support

import kotlinx.serialization.Serializable

/** The `ticket` Support's widget endpoint takes (`POST /api/widget/v1/tickets`). */
@Serializable
data class NewTicket(
    val subject: String,
    val description: String,
    val category: String,
    /** Who reports: required when anonymous, a fallback when the request carries a verified token. */
    val reporter: TicketReporter,
    val locale: String,
    val context: TicketContext,
)

@Serializable
data class TicketReporter(val name: String, val email: String, val locale: String)

@Serializable
data class TicketContext(val appVersion: String, val userAgent: String, val metadata: Map<String, String>)

/** Builds the ticket from the form and the details, within Support's limits. */
object TicketPayload {
    fun build(form: ReportForm, details: ReportDetails, locale: String): NewTicket {
        val lang = language(locale)
        return NewTicket(
            subject = form.title.trim().take(SupportLimits.TITLE_MAX),
            description = form.description.trim().take(SupportLimits.DESCRIPTION_MAX),
            category = form.type.wire,
            reporter = TicketReporter(
                name = form.name.trim().take(SupportLimits.NAME_MAX),
                email = form.email.trim().take(SupportLimits.EMAIL_MAX),
                locale = lang,
            ),
            locale = lang,
            context = TicketContext(
                appVersion = details.appVersion.take(SupportLimits.APP_VERSION_MAX),
                userAgent = details.userAgent.take(SupportLimits.USER_AGENT_MAX),
                metadata = clamp(details.metadata),
            ),
        )
    }

    /**
     * The language Support answers in: it writes in English and Spanish, Spanish for any language
     * but English. The full tag goes in the metadata (`locale`).
     */
    fun language(tag: String): String = if (tag.trim().lowercase().startsWith("en")) "en" else "es"

    /** At most 20 keys, of at most 40 characters, and values of at most 300; empty values left out. */
    fun clamp(metadata: Map<String, String>): Map<String, String> =
        metadata.entries
            .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
            .take(SupportLimits.METADATA_MAX_KEYS)
            .associate { (k, v) -> k.take(SupportLimits.METADATA_KEY_MAX) to v.take(SupportLimits.METADATA_VALUE_MAX) }
}
