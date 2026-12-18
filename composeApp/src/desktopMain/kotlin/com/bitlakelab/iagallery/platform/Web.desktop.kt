package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.awt.Desktop
import java.net.URI

/** No web view in the desktop app: pages open in the browser instead. */
actual val inlineWebViews: Boolean = false

@Composable
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean) = Unit

class DesktopActions : PlatformActions {
    override fun openUrl(url: String): Boolean = runCatching {
        val d = Desktop.getDesktop()
        if (url.startsWith("mailto:") && d.isSupported(Desktop.Action.MAIL)) d.mail(URI(url)) else d.browse(URI(url))
        true
    }.getOrDefault(false)

    /** Writes [text] to a temporary file and opens it with the app that takes it (Contacts, Calendar). */
    private fun openFile(name: String, text: String): Boolean = runCatching {
        val f = java.io.File(System.getProperty("java.io.tmpdir"), "iagallery-$name")
        f.writeText(text)
        Desktop.getDesktop().open(f)
        true
    }.getOrDefault(false)

    override fun createContact(firstName: String, lastName: String, phone: String, email: String): ActionOutcome =
        if (openFile("contact.vcf", vCard(firstName, lastName, phone, email))) ActionOutcome(true, "Opened the new contact $firstName $lastName.")
        else ActionOutcome(false, "No contacts app took the contact card.")

    override fun createCalendarEvent(title: String, start: kotlinx.datetime.LocalDateTime): ActionOutcome =
        if (openFile("event.ics", icsEvent(title, start))) ActionOutcome(true, "Opened the new event \"$title\" at $start.")
        else ActionOutcome(false, "No calendar app took the event.")

    override fun openWifiSettings(): ActionOutcome {
        val mac = System.getProperty("os.name").lowercase().contains("mac")
        val ok = mac && runCatching {
            ProcessBuilder("open", "x-apple.systempreferences:com.apple.Network-Settings.extension").start().waitFor() == 0
        }.getOrDefault(false)
        return if (ok) ActionOutcome(true, "Opened the network settings.") else super.openWifiSettings()
    }
}
