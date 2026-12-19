package com.bitlakelab.cavchat.support

/** Why the form cannot be sent yet, one per field. */
enum class FormProblem { TitleMissing, DescriptionMissing, NameMissing, EmailInvalid, ImagesTooLarge }

object ReportValidation {
    /** Support's own check, loosely: something@domain.tld with no spaces. */
    private val EMAIL = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    fun isEmail(s: String): Boolean = s.length <= SupportLimits.EMAIL_MAX && EMAIL.matches(s)

    /** What stops [form] from being sent, in the order the fields appear; empty when it can go. */
    fun problems(form: ReportForm): Set<FormProblem> = buildSet {
        if (form.title.isBlank()) add(FormProblem.TitleMissing)
        if (form.description.isBlank()) add(FormProblem.DescriptionMissing)
        if (form.name.isBlank()) add(FormProblem.NameMissing)
        if (!isEmail(form.email.trim())) add(FormProblem.EmailInvalid)
        if (form.images.sumOf { it.bytes.size } > SupportLimits.IMAGES_MAX_TOTAL_BYTES) add(FormProblem.ImagesTooLarge)
    }
}
