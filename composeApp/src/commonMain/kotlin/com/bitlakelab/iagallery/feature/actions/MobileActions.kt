/*
 * Ported from Google AI Edge Gallery (customtasks/mobileactions), Copyright 2025 Google LLC,
 * Apache License 2.0. The tool declarations are those of the google/mobile-actions dataset the
 * Mobile Actions model was tuned on.
 */
package com.bitlakelab.iagallery.feature.actions

import com.bitlakelab.cavs.mesh.ToolSpec
import com.bitlakelab.iagallery.feature.agent.ToolResult
import com.bitlakelab.iagallery.feature.chat.ToolCard
import com.bitlakelab.iagallery.platform.ActionOutcome
import com.bitlakelab.iagallery.platform.PlatformActions
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock

/** Mobile Actions: FunctionGemma's function calls, done by the platform. */
class MobileActions(private val actions: PlatformActions, private val clock: Clock = Clock.System) {

    val specs: List<ToolSpec> = listOf(
        ToolSpec("turn_off_flashlight", "Turns the flashlight off.", """{"type":"OBJECT","properties":{}}"""),
        ToolSpec("open_wifi_settings", "Opens the Wi-Fi settings.", """{"type":"OBJECT","properties":{}}"""),
        ToolSpec(
            "create_calendar_event", "Creates a new calendar event.",
            """{"type":"OBJECT","properties":{"title":{"type":"STRING","description":"The title of the event."},"datetime":{"type":"STRING","description":"The date and time of the event in the format YYYY-MM-DDTHH:MM:SS."}},"required":["title","datetime"]}""",
        ),
        ToolSpec(
            "show_map", "Shows a location on the map.",
            """{"type":"OBJECT","properties":{"query":{"type":"STRING","description":"The location to search for. May be the name of a place, a business, or an address."}},"required":["query"]}""",
        ),
        ToolSpec(
            "send_email", "Sends an email.",
            """{"type":"OBJECT","properties":{"subject":{"type":"STRING","description":"The subject of the email."},"body":{"type":"STRING","description":"The body of the email."},"to":{"type":"STRING","description":"The email address of the recipient."}},"required":["to","subject"]}""",
        ),
        ToolSpec("turn_on_flashlight", "Turns the flashlight on.", """{"type":"OBJECT","properties":{}}"""),
        ToolSpec(
            "create_contact", "Creates a contact in the phone's contact list.",
            """{"type":"OBJECT","properties":{"first_name":{"type":"STRING","description":"The first name of the contact."},"last_name":{"type":"STRING","description":"The last name of the contact."},"phone_number":{"type":"STRING","description":"The phone number of the contact."},"email":{"type":"STRING","description":"The email address of the contact."}},"required":["first_name","last_name"]}""",
        ),
    )

    /** Gallery's system prompt: the instruction, then the current date and time the model resolves dates against. */
    fun systemPrompt(): String {
        val now = clock.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val stamp = now.toString().substringBefore('.').let { if (it.length == 16) "$it:00" else it }
        val day = now.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }
        return "You are a model that can do function calling with the following functions\n" +
            "Current date and time given in YYYY-MM-DDTHH:MM:SS format: $stamp\nDay of week is $day"
    }

    private val json = Json { isLenient = true }

    fun call(name: String, argumentsJson: String): ToolResult {
        val a = runCatching { json.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        fun s(vararg keys: String) = keys.firstNotNullOfOrNull { (a[it] as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val call = "$name(" + a.entries.joinToString(", ") { (k, v) -> "$k=${(v as? JsonPrimitive)?.contentOrNull ?: v}" } + ")"
        val (title, outcome) = when (name) {
            "turn_on_flashlight", "turnOnFlashlight" -> "Flashlight on" to actions.flashlight(true)
            "turn_off_flashlight", "turnOffFlashlight" -> "Flashlight off" to actions.flashlight(false)
            "create_contact", "createContact" -> {
                val first = s("first_name", "firstName"); val last = s("last_name", "lastName")
                "New contact: $first $last".trim() to actions.createContact(first, last, s("phone_number", "phoneNumber"), s("email"))
            }
            "send_email", "sendEmail" -> {
                val to = s("to")
                "Email to $to" to (
                    if (actions.sendEmail(to, s("subject"), s("body"))) ActionOutcome(true, "The mail app opened with the email to $to.")
                    else ActionOutcome(false, "No mail app.")
                    )
            }
            "show_map", "showLocationOnMap" -> {
                val q = s("query", "location")
                "Map: $q" to actions.showMap(q)
            }
            "open_wifi_settings", "openWifiSettings" -> "Wi-Fi settings" to actions.openWifiSettings()
            "create_calendar_event", "createCalendarEvent" -> {
                val title = s("title")
                val at = parseDateTime(s("datetime"))
                "Event: $title" to (
                    if (at == null) ActionOutcome(false, "The date and time '${s("datetime")}' is not YYYY-MM-DDTHH:MM:SS.")
                    else actions.createCalendarEvent(title, at)
                    )
            }
            else -> "Unknown function" to ActionOutcome(false, "There is no action called $name.")
        }
        val text = if (outcome.done) """{"result":"success"}""" else """{"error":${JsonPrimitive(outcome.message)}}"""
        return ToolResult(text, ToolCard(title = title, text = outcome.message + "\n\n" + call))
    }

    companion object {
        fun parseDateTime(s: String): LocalDateTime? {
            val t = s.trim().replace(' ', 'T')
            return runCatching { LocalDateTime.parse(t) }.getOrNull()
                ?: runCatching { LocalDateTime.parse("${t}:00") }.getOrNull()
        }
    }
}
