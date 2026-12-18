package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.toInstant
import platform.AVFoundation.hasTorch
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.AVFoundation.setTorchMode
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.WebKit.WKContentWorld
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration

/** A WKWebView per run; callAsyncJavaScript awaits the page's promise. */
@OptIn(ExperimentalForeignApi::class)
class IosJsEngine : JsEngine {
    override val available = true

    override suspend fun run(pagePath: String, data: String): String = withContext(Dispatchers.Main) {
        val web = WKWebView(frame = CGRectMake(0.0, 0.0, 10.0, 10.0), configuration = WKWebViewConfiguration())
        val file = NSURL.fileURLWithPath(pagePath)
        web.loadFileURL(file, allowingReadAccessToURL = file.URLByDeletingLastPathComponent!!.URLByDeletingLastPathComponent!!)
        withTimeout(60_000) {
            while (web.loading) delay(50)
            val done = CompletableDeferred<String>()
            web.callAsyncJavaScript(
                """
                for (let i = 0; i < 100 && typeof window.ai_edge_gallery_get_result !== 'function'; i++)
                  await new Promise(r => setTimeout(r, 50));
                const r = await window.ai_edge_gallery_get_result(data);
                return typeof r === 'string' ? r : JSON.stringify(r);
                """.trimIndent(),
                arguments = mapOf<Any?, Any?>("data" to data),
                inFrame = null,
                inContentWorld = WKContentWorld.pageWorld,
            ) { result, error ->
                done.complete((result as? String) ?: "{\"error\":\"${error?.localizedDescription ?: "no result"}\"}")
            }
            done.await()
        }
    }
}

actual val inlineWebViews: Boolean = true

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean) {
    UIKitView(
        factory = {
            WKWebView(frame = CGRectMake(0.0, 0.0, 300.0, 300.0), configuration = WKWebViewConfiguration()).apply {
                val u = NSURL.URLWithString(url)
                if (iframe) {
                    loadHTMLString(iframePage(url), baseURL = NSURL.URLWithString("https://localhost/"))
                } else if (u != null) {
                    if (u.isFileURL()) loadFileURL(u, allowingReadAccessToURL = u.URLByDeletingLastPathComponent!!.URLByDeletingLastPathComponent!!)
                    else loadRequest(platform.Foundation.NSURLRequest.requestWithURL(u))
                }
            }
        },
        modifier = modifier,
    )
}

class IosActions : PlatformActions {
    override fun openUrl(url: String): Boolean {
        val u = NSURL.URLWithString(url) ?: return false
        UIApplication.sharedApplication.openURL(u, options = emptyMap<Any?, Any?>(), completionHandler = null)
        return true
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun flashlight(on: Boolean): ActionOutcome {
        val device = platform.AVFoundation.AVCaptureDevice.defaultDeviceWithMediaType(platform.AVFoundation.AVMediaTypeVideo)
        if (device == null || !device.hasTorch()) return ActionOutcome(false, "This device has no flashlight.")
        if (!device.lockForConfiguration(null)) return ActionOutcome(false, "The flashlight is busy.")
        device.setTorchMode(if (on) platform.AVFoundation.AVCaptureTorchModeOn else platform.AVFoundation.AVCaptureTorchModeOff)
        device.unlockForConfiguration()
        return ActionOutcome(true, if (on) "I've turned on the flashlight." else "I've turned off the flashlight.")
    }

    override fun createContact(firstName: String, lastName: String, phone: String, email: String): ActionOutcome {
        val contact = platform.Contacts.CNMutableContact()
        contact.setGivenName(firstName)
        contact.setFamilyName(lastName)
        if (phone.isNotBlank()) {
            contact.setPhoneNumbers(listOf(
                platform.Contacts.CNLabeledValue.labeledValueWithLabel(
                    platform.Contacts.CNLabelPhoneNumberMobile, platform.Contacts.CNPhoneNumber.phoneNumberWithStringValue(phone),
                ),
            ))
        }
        if (email.isNotBlank()) {
            contact.setEmailAddresses(listOf(platform.Contacts.CNLabeledValue.labeledValueWithLabel(platform.Contacts.CNLabelHome, email as platform.Foundation.NSString)))
        }
        onMain {
            val form = platform.ContactsUI.CNContactViewController.viewControllerForNewContact(contact)
            form.delegate = contactCloser
            IosPresenter.present(platform.UIKit.UINavigationController(rootViewController = form))
        }
        return ActionOutcome(true, "Opened the new contact $firstName $lastName.")
    }

    override fun showMap(query: String): ActionOutcome =
        if (openUrl("https://maps.apple.com/?q=${PlatformActions.encode(query)}")) ActionOutcome(true, "Showing $query on the map.")
        else super.showMap(query)

    override fun openWifiSettings(): ActionOutcome =
        if (openUrl(platform.UIKit.UIApplicationOpenSettingsURLString)) {
            ActionOutcome(true, "Opened Settings (iOS lets apps open only their own page; Wi-Fi is at the top).")
        } else {
            ActionOutcome(false, "Settings could not be opened.")
        }

    override fun createCalendarEvent(title: String, start: kotlinx.datetime.LocalDateTime): ActionOutcome {
        val begin = start.toInstant(kotlinx.datetime.TimeZone.currentSystemDefault()).toEpochMilliseconds() / 1000.0
        onMain {
            val store = platform.EventKit.EKEventStore()
            val event = platform.EventKit.EKEvent.eventWithEventStore(store)
            event.title = title
            event.startDate = platform.Foundation.NSDate.dateWithTimeIntervalSince1970(begin)
            event.endDate = platform.Foundation.NSDate.dateWithTimeIntervalSince1970(begin + 3600)
            val form = platform.EventKitUI.EKEventEditViewController()
            form.eventStore = store
            form.event = event
            form.editViewDelegate = eventCloser
            IosPresenter.present(form)
        }
        return ActionOutcome(true, "Opened the new event \"$title\" at $start.")
    }
}

// delegates are weak references: these keep them alive
private val contactCloser = ContactFormCloser()
private val eventCloser = EventFormCloser()

/** Closes the new-contact form when it is saved or cancelled. */
private class ContactFormCloser : platform.darwin.NSObject(), platform.ContactsUI.CNContactViewControllerDelegateProtocol {
    override fun contactViewController(viewController: platform.ContactsUI.CNContactViewController, didCompleteWithContact: platform.Contacts.CNContact?) {
        viewController.dismissViewControllerAnimated(true, completion = null)
    }
}

/** Closes the new-event form when it is saved or cancelled. */
private class EventFormCloser : platform.darwin.NSObject(), platform.EventKitUI.EKEventEditViewDelegateProtocol {
    override fun eventEditViewController(controller: platform.EventKitUI.EKEventEditViewController, didCompleteWithAction: platform.EventKitUI.EKEventEditViewAction) {
        controller.dismissViewControllerAnimated(true, completion = null)
    }
}
