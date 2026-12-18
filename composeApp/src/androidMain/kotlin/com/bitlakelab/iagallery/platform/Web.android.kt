package com.bitlakelab.iagallery.platform

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlinx.datetime.toInstant

/** A hidden WebView per run: loads the skill's page, then awaits its ai_edge_gallery_get_result(data). */
class AndroidJsEngine(private val context: Context) : JsEngine {
    override val available = true

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun run(pagePath: String, data: String): String = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<String>()
        val web = WebView(context)
        try {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            @Suppress("DEPRECATION")
            web.settings.allowFileAccess = true
            web.addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun result(value: String?) { done.complete(value ?: "") }
                },
                "IagBridge",
            )
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    val arg = JSONObject.quote(data)
                    view.evaluateJavascript(
                        """
                        (async () => {
                          try {
                            for (let i = 0; i < 100 && typeof window.ai_edge_gallery_get_result !== 'function'; i++)
                              await new Promise(r => setTimeout(r, 50));
                            const r = await window.ai_edge_gallery_get_result($arg);
                            IagBridge.result(typeof r === 'string' ? r : JSON.stringify(r));
                          } catch (e) { IagBridge.result(JSON.stringify({error: String(e)})); }
                        })();
                        """.trimIndent(),
                        null,
                    )
                }
            }
            web.loadUrl("file://$pagePath")
            withTimeout(60_000) { done.await() }
        } finally {
            Handler(Looper.getMainLooper()).post { web.destroy() }
        }
    }
}

actual val inlineWebViews: Boolean = true

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                @Suppress("DEPRECATION")
                settings.allowFileAccess = true
                webViewClient = WebViewClient()
                if (iframe) loadDataWithBaseURL("https://localhost/", iframePage(url), "text/html", "utf-8", null) else loadUrl(url)
            }
        },
    )
}

class AndroidActions(private val context: Context) : PlatformActions {
    override fun openUrl(url: String): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private fun start(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    override fun flashlight(on: Boolean): ActionOutcome {
        val cameras = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
        return try {
            val id = cameras.cameraIdList.firstOrNull { id ->
                cameras.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ActionOutcome(false, "This device has no flashlight.")
            cameras.setTorchMode(id, on)
            ActionOutcome(true, if (on) "I've turned on the flashlight." else "I've turned off the flashlight.")
        } catch (e: Exception) {
            ActionOutcome(false, "The flashlight could not be switched: ${e.message}")
        }
    }

    override fun createContact(firstName: String, lastName: String, phone: String, email: String): ActionOutcome {
        val intent = Intent(android.provider.ContactsContract.Intents.Insert.ACTION)
            .setType(android.provider.ContactsContract.RawContacts.CONTENT_TYPE)
            .putExtra(android.provider.ContactsContract.Intents.Insert.NAME, listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" "))
        if (phone.isNotBlank()) intent.putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, phone)
        if (email.isNotBlank()) intent.putExtra(android.provider.ContactsContract.Intents.Insert.EMAIL, email)
        return if (start(intent)) ActionOutcome(true, "Opened the new contact $firstName $lastName.") else ActionOutcome(false, "No contacts app.")
    }

    override fun showMap(query: String): ActionOutcome =
        if (start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query))))) ActionOutcome(true, "Showing $query on the map.")
        else super.showMap(query)

    override fun openWifiSettings(): ActionOutcome =
        if (start(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))) ActionOutcome(true, "Opened the Wi-Fi settings.")
        else ActionOutcome(false, "The Wi-Fi settings could not be opened.")

    override fun createCalendarEvent(title: String, start: kotlinx.datetime.LocalDateTime): ActionOutcome {
        val begin = start.toInstant(kotlinx.datetime.TimeZone.currentSystemDefault()).toEpochMilliseconds()
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, title)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, begin + 3_600_000)
        return if (start(intent)) ActionOutcome(true, "Opened the new event \"$title\" at $start.") else ActionOutcome(false, "No calendar app.")
    }

    override fun sendEmail(to: String, subject: String, body: String): Boolean = try {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
