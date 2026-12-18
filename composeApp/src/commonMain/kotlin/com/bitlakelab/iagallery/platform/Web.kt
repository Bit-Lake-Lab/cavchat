package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Runs a skill's script page in a hidden web view and returns what its
 * `window.ai_edge_gallery_get_result(data)` resolves to (Gallery's skill contract).
 */
interface JsEngine {
    /** False where the platform has no web view (desktop): skills with scripts then need a native version. */
    val available: Boolean

    /** [pagePath] is a file on this device; [data] the JSON string the model passed. */
    suspend fun run(pagePath: String, data: String): String
}

/** A calendar file (RFC 5545) for one event of an hour, for platforms that hand `.ics` files to the calendar app. */
fun icsEvent(title: String, start: kotlinx.datetime.LocalDateTime): String {
    fun stamp(t: kotlinx.datetime.LocalDateTime) = buildString {
        append(t.year.toString().padStart(4, '0')); append(t.month.ordinal.plus(1).toString().padStart(2, '0'))
        append(t.day.toString().padStart(2, '0')); append('T')
        append(t.hour.toString().padStart(2, '0')); append(t.minute.toString().padStart(2, '0')); append(t.second.toString().padStart(2, '0'))
    }
    val end = kotlinx.datetime.LocalDateTime(start.date, start.time).let { s ->
        if (s.hour < 23) kotlinx.datetime.LocalDateTime(s.date, kotlinx.datetime.LocalTime(s.hour + 1, s.minute, s.second)) else s
    }
    val clean = title.replace("\n", " ").replace(",", "\\,").replace(";", "\\;")
    return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//BitLake Lab//IA Gallery//EN\r\nBEGIN:VEVENT\r\n" +
        "UID:${stamp(start)}-${clean.hashCode().toUInt()}@iagallery\r\nDTSTAMP:${stamp(start)}\r\n" +
        "DTSTART:${stamp(start)}\r\nDTEND:${stamp(end)}\r\nSUMMARY:$clean\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
}

/** A vCard 3.0 for one contact. */
fun vCard(firstName: String, lastName: String, phone: String, email: String): String = buildString {
    append("BEGIN:VCARD\r\nVERSION:3.0\r\n")
    append("N:$lastName;$firstName;;;\r\nFN:${listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")}\r\n")
    if (phone.isNotBlank()) append("TEL;TYPE=CELL:$phone\r\n")
    if (email.isNotBlank()) append("EMAIL:$email\r\n")
    append("END:VCARD\r\n")
}

object NoJsEngine : JsEngine {
    override val available = false
    override suspend fun run(pagePath: String, data: String): String = error("no web view on this platform")
}

/** Whether [WebPage] can show pages inline here. */
expect val inlineWebViews: Boolean

/** A web page inside the app (a skill's view, a map); where there is no web view, nothing. */
@Composable
expect fun WebPage(url: String, modifier: Modifier = Modifier, iframe: Boolean = false)

/** A page holding [url] in a full-size iframe, for pages that only render framed. */
fun iframePage(url: String): String {
    val src = url.replace("&", "&amp;").replace("\"", "&quot;")
    return "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<style>html,body,iframe{margin:0;width:100%;height:100%;border:0}</style></head>" +
        "<body><iframe src=\"$src\" allowfullscreen></iframe></body></html>"
}

/** What a device action did; [done] is false when this platform cannot do it, and [message] says why. */
data class ActionOutcome(val done: Boolean, val message: String)

/** Things the app hands to the platform: links, mail, and Mobile Actions' device actions. */
interface PlatformActions {
    /** Opens [url] in the browser or the app that handles it (maps, mail). */
    fun openUrl(url: String): Boolean

    fun sendEmail(to: String, subject: String, body: String): Boolean =
        openUrl("mailto:${encode(to)}?subject=${encode(subject)}&body=${encode(body)}")

    fun flashlight(on: Boolean): ActionOutcome = ActionOutcome(false, "This device has no flashlight the app can switch.")

    /** Opens the platform's new-contact form, filled in. */
    fun createContact(firstName: String, lastName: String, phone: String, email: String): ActionOutcome =
        ActionOutcome(false, "This platform has no contacts app the app can open.")

    fun showMap(query: String): ActionOutcome =
        if (openUrl("https://maps.google.com/maps?q=${encode(query)}")) ActionOutcome(true, "Showing $query on the map.")
        else ActionOutcome(false, "No app could open the map.")

    fun openWifiSettings(): ActionOutcome = ActionOutcome(false, "This platform has no Wi-Fi settings the app can open.")

    /** Opens the platform's new-event form, filled in; [start] is local time. */
    fun createCalendarEvent(title: String, start: kotlinx.datetime.LocalDateTime): ActionOutcome =
        ActionOutcome(false, "This platform has no calendar the app can open.")

    companion object {
        fun encode(s: String): String = buildString {
            s.encodeToByteArray().forEach { b ->
                val c = b.toInt().toChar()
                if (c.isLetterOrDigit() && b >= 0 || c in "-_.~") append(c) else append('%' + (b.toInt() and 0xff).toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}
