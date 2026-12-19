package com.bitlakelab.cavchat.support

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TicketPayloadTest {
    private val details = ReportDetails("0.1.0", "CavChat/0.1.0 (android 15; Google Pixel 9)", mapOf("platform" to "android", "screen" to "settings"))

    @Test
    fun aTicketCarriesTheFormTheReporterAndTheDetails() {
        val form = ReportForm(ReportType.Idea, "  Dark mode for the picker ", "\nIt is too bright at night.\n", name = " Ana ", email = " ana@example.com ")
        val t = TicketPayload.build(form, details, "es-ES")
        assertEquals("Dark mode for the picker", t.subject)
        assertEquals("It is too bright at night.", t.description)
        assertEquals("feature", t.category)
        // Support answers in English or Spanish
        assertEquals(TicketReporter("Ana", "ana@example.com", "es"), t.reporter)
        assertEquals("es", t.locale)
        assertEquals(TicketContext("0.1.0", details.userAgent, details.metadata), t.context)
    }

    @Test
    fun everyTypeHasTheNameSupportGivesIt() {
        assertEquals(listOf("bug", "problem", "feature", "question", "feedback"), ReportType.entries.map { it.wire })
    }

    @Test
    fun textsAreCutToSupportsLimits() {
        val form = ReportForm(title = "t".repeat(400), description = "d".repeat(9000), name = "n".repeat(200), email = "a@b.co")
        val long = ReportDetails("v".repeat(80), "u".repeat(500), emptyMap())
        val t = TicketPayload.build(form, long, "en-US-x-very-long")
        assertEquals(160, t.subject.length)
        assertEquals(8000, t.description.length)
        assertEquals(120, t.reporter.name.length)
        assertEquals("en", t.locale)
        assertEquals(60, t.context.appVersion.length)
        assertEquals(400, t.context.userAgent.length)
    }

    @Test
    fun theLanguageIsEnglishOrSpanish() {
        assertEquals("en", TicketPayload.language("en-GB"))
        assertEquals("en", TicketPayload.language("EN"))
        assertEquals("es", TicketPayload.language("es-MX"))
        assertEquals("es", TicketPayload.language("fr-FR"))
        assertEquals("es", TicketPayload.language(""))
    }

    @Test
    fun atMostTwentyMetadataKeysGo() {
        val many = (1..30).associate { "key_$it" to "v$it" }
        val kept = TicketPayload.clamp(many)
        assertEquals(20, kept.size)
        assertEquals((1..20).map { "key_$it" }, kept.keys.toList())
    }

    @Test
    fun metadataKeysAndValuesAreClampedAndEmptyOnesLeftOut() {
        val m = TicketPayload.clamp(mapOf("k".repeat(50) to "v".repeat(400), "empty" to "", " " to "x", "model" to "gemma"))
        assertEquals(setOf("k".repeat(40), "model"), m.keys)
        assertEquals(300, m["k".repeat(40)]!!.length)
    }

    @Test
    fun theJsonHasTheFieldNamesOfTheWidgetSchema() {
        val t = TicketPayload.build(ReportForm(title = "T", description = "D", name = "N", email = "n@x.io"), details, "en")
        val o = Json.parseToJsonElement(Json.encodeToString(NewTicket.serializer(), t)).jsonObject
        assertEquals(setOf("subject", "description", "category", "reporter", "locale", "context"), o.keys)
        val context = o["context"]!!.jsonObject
        assertEquals(setOf("appVersion", "userAgent", "metadata"), context.keys)
        assertEquals("settings", context["metadata"]!!.jsonObject["screen"]!!.jsonPrimitive.content)
        assertEquals(setOf("name", "email", "locale"), o["reporter"]!!.jsonObject.keys)
    }

    @Test
    fun theFormNeedsATitleADescriptionANameAndAnEmail() {
        assertEquals(
            setOf(FormProblem.TitleMissing, FormProblem.DescriptionMissing, FormProblem.NameMissing, FormProblem.EmailInvalid),
            ReportValidation.problems(ReportForm(title = "  ", email = "nope")),
        )
        assertEquals(emptySet(), ReportValidation.problems(ReportForm(title = "T", description = "D", name = "N", email = " a@b.co ")))
        assertFalse(ReportValidation.isEmail("a b@c.de"))
        assertFalse(ReportValidation.isEmail("a@b"))
        assertTrue(ReportValidation.isEmail("admin@bitlakelab.com"))
    }

    @Test
    fun imagesTooLargeTogetherAreAProblem() {
        val big = ReportImage("a.jpg", "image/jpeg", ByteArray(SupportLimits.IMAGES_MAX_TOTAL_BYTES / 2 + 1))
        val form = ReportForm(title = "T", description = "D", name = "N", email = "a@b.co", images = listOf(big, big))
        assertEquals(setOf(FormProblem.ImagesTooLarge), ReportValidation.problems(form))
    }

    @Test
    fun theTicketLinkIsTheReportersPrivatePage() {
        val c = SupportConfig("https://support.example.com/", "pk_0123456789abcdefXYZ")
        assertTrue(c.enabled)
        assertEquals("https://support.example.com/api/widget/v1/tickets", c.ticketsUrl)
        assertEquals("https://support.example.com/t/abc%2F1?k=k%2By", c.ticketLink("abc/1", "k+y"))
    }

    @Test
    fun withoutAPublicKeyReportingIsOff() {
        assertFalse(SupportConfig("https://support.example.com", "").enabled)
        assertFalse(SupportConfig("https://support.example.com", "psk_secret_is_not_a_widget_key").enabled)
        assertFalse(SupportConfig("", "pk_0123456789abcdefXYZ").enabled)
    }

    @Test
    fun launchOptionsPointAtAnotherServerOnlyWhereAllowed() {
        val built = SupportConfig("https://support.example.com", "pk_0123456789abcdefXYZ")
        val values = mapOf("support-url" to "http://127.0.0.1:9", "support-key" to "")
        assertEquals(built, SupportConfig.resolve(false, values, built))
        assertEquals(SupportConfig("http://127.0.0.1:9", ""), SupportConfig.resolve(true, values, built))
        assertEquals(built, SupportConfig.resolve(true, emptyMap(), built))
    }
}
