package com.bitlakelab.cavchat.platform

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean, stayOn: String?) {
    AndroidView(
        // a WebView draws over what is around it otherwise
        modifier = modifier.clipToBounds(),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                @Suppress("DEPRECATION")
                settings.allowFileAccess = stayOn == null
                webViewClient = if (stayOn == null) WebViewClient() else object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val to = request.url.toString()
                        if (to.startsWith(stayOn)) return false
                        if (request.hasGesture() && request.url.scheme in setOf("http", "https")) AndroidActions(view.context).openUrl(to)
                        return true
                    }
                }
                if (iframe) loadDataWithBaseURL("https://localhost/", iframePage(url), "text/html", "utf-8", null) else loadUrl(url)
                tag = url
            }
        },
        update = { web -> if (!iframe && web.tag != url) { web.tag = url; web.loadUrl(url) } },
        onRelease = { it.destroy() },
    )
}

class AndroidActions(private val context: Context) : PlatformActions {
    override fun openUrl(url: String): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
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
